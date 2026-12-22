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
import com.cuelens.app.camera.PreRollCheckEngine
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

@Composable
fun CameraCueScreen(
    project: ProjectEntity?,
    slots: List<ShotSlotEntity>,
    clips: List<ClipEntity>,
    lockedSlotId: Long?,
    gapRadar: GapRadarState,
    liveMetrics: FrameMetrics,
    lastCapturedClipId: Long?,
    vlmConfig: VlmConfig,
    isImporting: Boolean,
    isTablet: Boolean = false,
    liveDirectorHint: LiveDirectorHint? = null,
    isAnalyzingLiveScene: Boolean = false,
    voiceCueManager: VoiceCueManager,
    onLockSlot: (Long?) -> Unit,
    onCalibrateGapHint: (ShotType, Boolean) -> Unit = { _, _ -> },
    feedbackMessage: String? = null,
    onDismissFeedback: () -> Unit = {},
    onLiveMetrics: (FrameMetrics) -> Unit,
    onClipSaved: (filePath: String, durationMs: Long, voiceNote: String, bookmarksJson: String) -> Unit,
    onAttachVoiceNote: (clipId: Long, voiceNote: String) -> Unit,
    onImportFromGallery: (List<Uri>) -> Unit,
    onToggleEarphoneHints: (Boolean) -> Unit,
    onToggleLiveDirector: (Boolean) -> Unit = {},
    onAnalyzeLiveFrame: (String) -> Unit = {},
    onGoProjects: () -> Unit,
    onGoEdit: () -> Unit,
    onOpenStoryboard: () -> Unit = {},
    initialProMode: Boolean = false,
    proModeLaunchNonce: Int = 0,
    voiceCommandEnabled: Boolean = true,
    onToggleVoiceCommand: (Boolean) -> Unit = {},
    onRegisterCameraKeyHandler: (((Int) -> Boolean)?) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasAudioPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var showCameraPrivacyPrompt by remember { mutableStateOf(false) }
    var showGalleryPrivacyPrompt by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasCameraPerm = result[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        hasAudioPerm = result[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(6)
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportFromGallery(uris)
        }
    }

    val galleryMediaPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        galleryLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        )
    }

    fun requestSafeCameraPermission() {
        if (PrivacyConsentStore.hasConsented(context, PrivacyAccessType.CAMERA_MIC)) {
            permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        } else {
            showCameraPrivacyPrompt = true
        }
    }

    fun launchSafeGalleryPicker() {
        val perms = PrivacyConsentStore.galleryRuntimePermissions()
        val missingRuntime = perms.any {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (PrivacyConsentStore.hasConsented(context, PrivacyAccessType.GALLERY_MEDIA) && !missingRuntime) {
            galleryLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
            )
        } else {
            showGalleryPrivacyPrompt = true
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm || !hasAudioPerm) {
            requestSafeCameraPermission()
        }
    }

    if (showCameraPrivacyPrompt) {
        PrivacyAccessConsentDialog(
            type = PrivacyAccessType.CAMERA_MIC,
            onAllow = {
                showCameraPrivacyPrompt = false
                PrivacyConsentStore.recordConsent(context, PrivacyAccessType.CAMERA_MIC)
                permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
            },
            onDeny = { showCameraPrivacyPrompt = false }
        )
    }

    if (showGalleryPrivacyPrompt) {
        PrivacyAccessConsentDialog(
            type = PrivacyAccessType.GALLERY_MEDIA,
            onAllow = {
                showGalleryPrivacyPrompt = false
                PrivacyConsentStore.recordConsent(context, PrivacyAccessType.GALLERY_MEDIA)
                val missing = PrivacyConsentStore.galleryRuntimePermissions().filter {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }.toTypedArray()
                if (missing.isNotEmpty()) {
                    galleryMediaPermLauncher.launch(missing)
                } else {
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                }
            },
            onDeny = { showGalleryPrivacyPrompt = false }
        )
    }

    if (project == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(CueColors.BgCanvas)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            StudioCard(contentPadding = 22.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("请先选择或新建拍摄意图", color = CueColors.InkPrimary, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onGoProjects,
                        colors = ButtonDefaults.buttonColors(containerColor = CueColors.InkPrimary)
                    ) {
                        Text("前往意图画廊", color = CueColors.OnInkPrimary)
                    }
                }
            }
        }
        return
    }

    if (!hasCameraPerm) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(CueColors.BgCanvas)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            StudioCard(contentPadding = 22.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "需要相机与麦克风权限",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.InkPrimary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "CueLens 仅在手机本地进行取景分析、录像、语音场记转写与语音口令识别（16kHz 短窗关键词），绝不上传原始视频或音频。",
                        fontSize = 13.sp,
                        color = CueColors.InkSecondary
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = { requestSafeCameraPermission() },
                        colors = ButtonDefaults.buttonColors(containerColor = CueColors.InkPrimary)
                    ) {
                        Text("授权开启随拍场记", color = CueColors.OnInkPrimary)
                    }
                }
            }
        }
        return
    }

    var useFrontCamera by remember { mutableStateOf(false) }
    var currentZoomRatio by remember { mutableFloatStateOf(1.0f) }
    var minZoomRatio by remember { mutableFloatStateOf(1.0f) }
    var maxZoomRatio by remember { mutableFloatStateOf(2.0f) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    var previewUseCase by remember { mutableStateOf<Preview?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var analysisUseCase by remember { mutableStateOf<ImageAnalysis?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var recordingStartMs by remember { mutableLongStateOf(0L) }
    var recordingElapsedSec by remember { mutableIntStateOf(0) }

    var cameraHudNote by remember { mutableStateOf<String?>(null) }
    // 自研 ONNX 景别/美学模型路由器（进程级缓存；资产缺失/校验失败/推理异常时自动回退现有 EdgeINT8-MLP + 启发式）
    val visionRouter = remember { EdgeVisionAndroidLoader.from(context) }
    var pendingVoiceNote by remember { mutableStateOf("") }
    var showNoteDialog by remember { mutableStateOf(false) }
    var voiceStatusHint by remember { mutableStateOf<String?>(null) }
    var voiceEngineLabel by remember { mutableStateOf<String?>(null) }
    var isListeningVoice by remember { mutableStateOf(false) }

    var slotsExpanded by remember { mutableStateOf(false) }
    var telemetryExpanded by remember { mutableStateOf(false) }
    var showGridAndLevel by remember { mutableStateOf(true) }
    var showTeleprompter by remember { mutableStateOf(true) }
    val activeBookmarks = remember { mutableStateListOf<Long>() }

    // ------------------------------------------------------------------
    // 语音口令（免触打高光点 / 锁定槽位）：端侧离线 ASR 短窗关键词
    // 总开关来自 VlmConfig.voiceCommandEnabled；关键词保存在既有 cuelens_settings（不新增存储文件）。
    // 是否采集麦克风完全由 VoiceCommandMicPolicy 仲裁：待机独占、录像中同应用共享、说场记 / 录像切换时暂停。
    // ------------------------------------------------------------------
    var voiceHighlightKeywords by remember { mutableStateOf(VoiceCommandPreferences.loadHighlightKeywords(context)) }
    var voiceLockKeywords by remember { mutableStateOf(VoiceCommandPreferences.loadLockKeywords(context)) }
    val voiceCommandConfig = remember(voiceHighlightKeywords, voiceLockKeywords) {
        VoiceCommandConfig(
            highlightKeywords = voiceHighlightKeywords,
            lockSlotKeywords = voiceLockKeywords
        ).sanitized()
    }
    var showVoiceCommandDialog by remember { mutableStateOf(false) }
    var voiceCommandFeedback by remember { mutableStateOf<VoiceCommandFeedback?>(null) }
    var voiceCommandFeedbackSeq by remember { mutableIntStateOf(0) }
    var voiceCaptureError by remember { mutableStateOf<String?>(null) }
    var sharedCaptureSupported by remember { mutableStateOf(true) }
    var recordingStarted by remember { mutableStateOf(false) }
    var lifecycleStarted by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    val voiceModelReady = remember {
        runCatching {
            EdgeAsrModelManager.isModelAvailableFast(context, EdgeAsrModelPreset.PARAFORMER_ZH_SMALL)
        }.getOrDefault(false)
    }

    fun showVoiceCommandFeedback(
        title: String,
        detail: String,
        tone: VoiceCommandFeedbackTone,
        durationMs: Long = 2_400L
    ) {
        voiceCommandFeedbackSeq += 1
        voiceCommandFeedback = VoiceCommandFeedback(
            title = title,
            detail = detail,
            tone = tone,
            durationMs = durationMs
        )
    }

    // 事件回调通过 rememberUpdatedState 读取最新一次组合的槽位 / 录像 / 反馈状态，避免长生命周期监听器持有旧闭包
    val voiceCommandEventHandler = rememberUpdatedState<(VoiceCommandListenerEvent) -> Unit> { event ->
        when (event) {
            is VoiceCommandListenerEvent.CaptureStarted -> {
                if (event.mode == VoiceCommandCaptureMode.SHARED_RECORDING) sharedCaptureSupported = true
                voiceCaptureError = null
            }

            is VoiceCommandListenerEvent.CaptureFailed -> {
                if (event.mode == VoiceCommandCaptureMode.SHARED_RECORDING) {
                    // 本机 ROM 不支持录像时同应用双路采集：自动暂停口令监听，录像不受影响，录像结束自动恢复
                    sharedCaptureSupported = false
                    val detail = "${event.message}；已自动暂停语音口令（不影响录像），录像结束后自动恢复。"
                    voiceCaptureError = detail
                    showVoiceCommandFeedback(
                        title = "语音口令已暂停",
                        detail = detail,
                        tone = VoiceCommandFeedbackTone.WARNING,
                        durationMs = 3_600L
                    )
                } else {
                    voiceCaptureError = event.message
                    showVoiceCommandFeedback(
                        title = "语音口令暂不可用",
                        detail = "${event.message}；可继续手动点「标高光」或手动锁定槽位，切换开关 / 重新进入取景页会重试。",
                        tone = VoiceCommandFeedbackTone.WARNING,
                        durationMs = 3_200L
                    )
                }
            }

            is VoiceCommandListenerEvent.Recognized -> {
                val decision = event.decision
                val match = decision.match
                val keyword = match?.keyword.orEmpty()
                // 如实标注识别来源：端侧离线 ASR（短窗关键词匹配），并给出实际模型名与规则置信度
                val modelLabel = event.engineLabel
                    .substringAfter("(", "")
                    .substringBefore(")", "")
                    .ifBlank { event.engineLabel }
                val sourceText = "${VoiceCommandSource.EDGE_ASR_SHORT_WINDOW.shortLabel}（$modelLabel）"
                val scoreText = VoiceCommandRuntime.formatScore(match?.confidence ?: 0f)
                when (decision.outcome) {
                    VoiceCommandOutcome.ACCEPTED -> when (decision.action) {
                        VoiceCommandAction.MARK_HIGHLIGHT -> {
                            if (activeRecording != null) {
                                val tMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(200L)
                                activeBookmarks.add(tMs)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                // 录像中不播放提示音，避免被录进原声；仅震动 + 横幅
                                showVoiceCommandFeedback(
                                    title = "已打高光点 #${activeBookmarks.size} · 口令「$keyword」",
                                    detail = "${match?.kind?.displayName.orEmpty()} · 置信度 $scoreText（规则分）· 来源：$sourceText",
                                    tone = VoiceCommandFeedbackTone.SUCCESS
                                )
                            } else {
                                showVoiceCommandFeedback(
                                    title = "已听到口令「$keyword」，但当前未在录像",
                                    detail = "打高光口令仅在录像进行中生效，未写入高光点。来源：$sourceText",
                                    tone = VoiceCommandFeedbackTone.INFO
                                )
                            }
                        }

                        VoiceCommandAction.LOCK_SLOT -> {
                            val target = VoiceCommandTargetResolver.resolveLockTarget(
                                slots = slots.map { VoiceSlotOption(it.id, it.title, it.orderIndex, it.isCompleted) },
                                lockedSlotId = lockedSlotId,
                                liveDirectorMatchedTitle = liveDirectorHint?.takeIf { !it.isError }?.matchedSlotTitle,
                                gapRadarSuggestedTitle = gapRadar.nextSuggestedSlotTitle
                            )
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (target == null) {
                                showVoiceCommandFeedback(
                                    title = "当前没有可锁定的槽位",
                                    detail = "口令「$keyword」已识别 · 当前项目暂无镜头槽位 · 来源：$sourceText",
                                    tone = VoiceCommandFeedbackTone.WARNING
                                )
                            } else {
                                onLockSlot(target.slotId)
                                if (activeRecording == null) playVoiceCommandBeep()
                                showVoiceCommandFeedback(
                                    title = (if (target.willUnlock) "已解锁槽位「" else "已锁定槽位「") + target.title + "」",
                                    detail = "${target.basis} · 口令「$keyword」· 置信度 $scoreText（规则分）· 来源：$sourceText",
                                    tone = if (target.willUnlock) VoiceCommandFeedbackTone.INFO else VoiceCommandFeedbackTone.SUCCESS
                                )
                            }
                        }

                        null -> Unit
                    }

                    VoiceCommandOutcome.IGNORED_NOT_RECORDING -> {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (activeRecording == null) playVoiceCommandBeep()
                        showVoiceCommandFeedback(
                            title = "已听到口令「$keyword」，但当前未在录像",
                            detail = "打高光口令仅在录像进行中生效；现在可说「锁定槽位」锁定当前槽位。来源：$sourceText",
                            tone = VoiceCommandFeedbackTone.INFO
                        )
                    }

                    // NO_MATCH / BELOW_THRESHOLD / SUPPRESSED_DEBOUNCE / SUPPRESSED_COOLDOWN：
                    // 静默抑制，不震动、不弹横幅、不产生任何打点或锁定副作用。
                    else -> Unit
                }
            }
        }
    }
    val voiceCommandListener = remember {
        VoiceCommandListener(context) { event -> voiceCommandEventHandler.value(event) }
    }

    LaunchedEffect(voiceCommandConfig) {
        voiceCommandListener.updateConfig(voiceCommandConfig)
    }

    // 仅在前台可见（ON_START..ON_STOP）时允许口令监听；退到后台立即释放麦克风（由仲裁切到 INACTIVE）
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> lifecycleStarted = true
                Lifecycle.Event.ON_STOP -> lifecycleStarted = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        lifecycleStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(voiceCommandFeedbackSeq) {
        val current = voiceCommandFeedback ?: return@LaunchedEffect
        delay(current.durationMs)
        voiceCommandFeedback = null
    }

    // 取景教练开关：顶部工具栏图标胶囊与引导条「关闭」共用同一入口，并写入既有 cuelens_settings
    val cameraPrefs = remember { context.getSharedPreferences("cuelens_settings", Context.MODE_PRIVATE) }
    var showFramingCoach by remember {
        mutableStateOf(cameraPrefs.getBoolean(PREF_KEY_FRAMING_COACH, true))
    }

    // ------------------------------------------------------------------
    // Wave 1 现场增强：
    // 1) 幽灵叠影接镜（纯端侧尾帧 Sobel 边缘轮廓 + 质心对齐）
    // 2) 蓝牙耳机耳语导演 & 音量/媒体键盲操（强制防外放校验）
    // 3) 语速自适应贴镜提词器 2.0（麦克风冲突时诚实回退匀速）
    // ------------------------------------------------------------------
    var matchCutState by remember { mutableStateOf(MatchCutUiState()) }
    var matchCutExtraction by remember { mutableStateOf<MatchCutExtraction?>(null) }
    var matchCutOverlayBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var matchCutRefreshNonce by remember { mutableIntStateOf(0) }

    var earbudState by remember { mutableStateOf(EarbudDirectorState(enabled = vlmConfig.earphoneHintsEnabled)) }
    val teleprompterController = remember { TeleprompterController() }
    var teleprompterState by remember { mutableStateOf(teleprompterController.state) }
    var falseColorEnabled by remember { mutableStateOf(false) }
    var falseColorBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var showTimelapseBar by remember { mutableStateOf(false) }
    var timelapseState by remember { mutableStateOf(TimelapseSessionState()) }
    var timelapseAutoRunning by remember { mutableStateOf(false) }
    var timelapseEncodeNonce by remember { mutableIntStateOf(0) }
    var timelapseCaptureNonce by remember { mutableIntStateOf(0) }
    val timelapseDir = remember { File(context.filesDir, "timelapse").apply { mkdirs() } }
    val timelapseFrames = remember { mutableStateListOf<File>() }
    LaunchedEffect(timelapseDir) {
        val restored = withContext(Dispatchers.IO) {
            timelapseDir.listFiles { f -> f.isFile && f.extension.equals("jpg", ignoreCase = true) && f.length() > 0L }
                ?.sortedBy { it.name }
                .orEmpty()
        }
        if (restored.isNotEmpty() && timelapseFrames.isEmpty()) {
            timelapseFrames.addAll(restored)
            timelapseState = timelapseState.copy(capturedFrames = timelapseFrames.size)
        }
    }
    var hudCompactMode by remember {
        mutableStateOf(cameraPrefs.getBoolean("camera_hud_compact_mode", false))
    }
    val framingCoachTracker = remember { FramingCoachTracker() }
    var framingCoachState by remember { mutableStateOf<FramingCoachState?>(null) }
    // 水平仪最新角度（非 Compose State，避免传感器 60ms 更新触发重组；仅供 ImageAnalysis 节流帧读取）
    val horizonTiltRef = remember { floatArrayOf(0f) }
    // 取景视图实际像素尺寸（宽, 高），用于把分析帧坐标换算到可见区域
    val viewfinderSizeRef = remember { IntArray(2) }
    // 取景框底部控制区实测高度（px），让引导条始终浮在缩放胶囊 / 专业参数台上方
    var bottomDockHeightPx by remember { mutableIntStateOf(0) }

    var focusRingPoint by remember { mutableStateOf<Offset?>(null) }
    var horizonAngleDeg by remember { mutableFloatStateOf(0f) }
    var wasLeveled by remember { mutableStateOf(false) }
    var lastLiveAiRequestMs by remember { mutableLongStateOf(0L) }
    var lastLiveAiShot by remember { mutableStateOf<ShotType?>(null) }

    // 电影级专业相机参数（Blackmagic Cam / 飓风相机风格）
    var proSettings by remember { mutableStateOf(ProCameraSettings(enabled = initialProMode)) }
    // 桌面组件「专业开拍」每次点击都会递增 Nonce，即使用户中途手动退出专业模式也能再次一键开启。
    LaunchedEffect(initialProMode, proModeLaunchNonce) {
        if (initialProMode) {
            proSettings = proSettings.copy(enabled = true)
        }
    }
    var activeProControlTab by remember { mutableStateOf<String?>(null) }
    var aiAdviceBanner by remember { mutableStateOf<String?>(null) }
    // ✨ AI 配参：设备能力快照 + 1.5s 时间窗聚合 + 建议卡状态（应用 / 取消 / 恢复自动 / 撤销）
    var cameraCaps by remember { mutableStateOf(CameraCapabilities.DEFAULT) }
    var lastAdviceZone by remember { mutableStateOf<AdviceZone?>(null) }
    var aiAdviceRequest by remember { mutableIntStateOf(0) }
    var aiAdviceState by remember { mutableStateOf<AiAdviceUiState?>(null) }
    var settingsBeforeAdvice by remember { mutableStateOf<ProCameraSettings?>(null) }
    val aiMetricsWindow = remember { AiCameraMetricsWindow() }
    var vuTick by remember { mutableIntStateOf(0) }
    val storageSummary = remember(clips.size, activeRecording != null) {
        ProCameraController.queryStorageSummary(context)
    }

    LaunchedEffect(boundCamera, proSettings) {
        ProCameraController.applyProSettings(boundCamera, proSettings)
    }

    // 读取 Camera2 实际能力（ISO / 曝光时间 / EV / 帧率 / 手动模式 / 防抖），供配参夹取
    LaunchedEffect(boundCamera) {
        cameraCaps = ProCameraController.readCameraCapabilities(boundCamera)
    }

    // 持续把实时帧指标写入滚动时间窗（约 1.5 秒 / 最多 16 帧），配参时取中位数而非瞬时值
    LaunchedEffect(liveMetrics) {
        aiMetricsWindow.add(System.currentTimeMillis(), liveMetrics)
    }

    // 点按「✨ AI 配参」后：等待窗口内至少 3 帧 / 0.9 秒（最长 2.5 秒），再基于聚合证据推导建议
    LaunchedEffect(aiAdviceRequest) {
        if (aiAdviceRequest == 0) return@LaunchedEffect
        val startedAt = System.currentTimeMillis()
        while (true) {
            val now = System.currentTimeMillis()
            val enough = aiMetricsWindow.size >= 3 && aiMetricsWindow.spanMs(now) >= 900L
            if (enough || now - startedAt >= 2500L) break
            delay(120L)
        }
        val stable = aiMetricsWindow.snapshot(System.currentTimeMillis())
        val tpl = SceneTemplate.entries.firstOrNull { it.name == project.templateName } ?: SceneTemplate.CUSTOM
        val slotShot = slots.firstOrNull { it.id == lockedSlotId }?.let { ShotType.fromNameSafe(it.shotType) }
        val advice = AiCameraAdviceEngine.computeAdvice(
            stable = stable,
            template = tpl,
            current = proSettings,
            capabilities = cameraCaps,
            slotShotType = slotShot,
            previousZone = lastAdviceZone
        )
        lastAdviceZone = AdviceZone(advice.lightingZone, advice.motionZone)
        aiAdviceState = AiAdviceUiState.Ready(advice)
    }

    LaunchedEffect(proSettings.enabled, activeRecording != null) {
        if (proSettings.enabled) {
            while (proSettings.enabled) {
                vuTick = (vuTick + 1) % 100
                delay(180L)
            }
        }
    }

    val configuration = LocalConfiguration.current
    var displayRotation by remember { mutableIntStateOf(readCurrentDisplayRotation(context)) }

    LaunchedEffect(configuration) {
        displayRotation = readCurrentDisplayRotation(context)
    }

    DisposableEffect(context) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                displayRotation = readCurrentDisplayRotation(context)
            }
        }
        dm?.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        onDispose {
            dm?.unregisterDisplayListener(displayListener)
        }
    }

    LaunchedEffect(activeRecording != null) {
        if (activeRecording != null) {
            while (activeRecording != null) {
                recordingElapsedSec = ((System.currentTimeMillis() - recordingStartMs) / 1000L).toInt()
                delay(250L)
            }
        } else {
            recordingElapsedSec = 0
        }
    }

    LaunchedEffect(focusRingPoint) {
        if (focusRingPoint != null) {
            delay(1100L)
            focusRingPoint = null
        }
    }

    DisposableEffect(showGridAndLevel, showFramingCoach, displayRotation) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val deg = computeHorizonAngleDeg(event.values[0], event.values[1], displayRotation)
                horizonAngleDeg = horizonAngleDeg * 0.7f + deg * 0.3f
                horizonTiltRef[0] = horizonAngleDeg
                val isLevelNow = abs(horizonAngleDeg) <= 2.5f
                if (isLevelNow && !wasLeveled && showGridAndLevel) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                wasLeveled = isLevelNow
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        // 网格 / 水平仪或取景教练任一开启时才注册加速度计；两者都关闭即注销，避免无效耗电
        if ((showGridAndLevel || showFramingCoach) && accel != null) {
            sensorManager.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose {
            sensorManager?.unregisterListener(listener)
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember {
        PreviewView(context).apply {
            // COMPATIBLE (TextureView) 支持横竖屏动态旋转重排，并允许实时抓取正向取景帧给 AI 视觉导演
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    LaunchedEffect(displayRotation, previewUseCase, videoCapture, analysisUseCase) {
        previewUseCase?.targetRotation = displayRotation
        videoCapture?.targetRotation = displayRotation
        analysisUseCase?.targetRotation = displayRotation
        previewView.requestLayout()
    }

    DisposableEffect(Unit) {
        onDispose {
            // 离开取景页：立即释放语音口令采集与场记识别，归还麦克风
            voiceCommandListener.release()
            runCatching { activeRecording?.stop() }
            voiceCueManager.stopListening()
            analysisExecutor.shutdown()
        }
    }

    DisposableEffect(lifecycleOwner, hasCameraPerm, useFrontCamera, proSettings.resolutionLabel) {
        val future = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            try {
                val cameraProvider = future.get()
                val rotNow = readCurrentDisplayRotation(context)
                val preview = Preview.Builder()
                    .setTargetRotation(rotNow)
                    .build()
                    .also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                previewUseCase = preview
                val qualitySelector = when (proSettings.resolutionLabel) {
                    "4K" -> QualitySelector.fromOrderedList(listOf(Quality.UHD, Quality.FHD, Quality.HD))
                    "720P" -> QualitySelector.fromOrderedList(listOf(Quality.HD, Quality.SD))
                    else -> QualitySelector.fromOrderedList(listOf(Quality.FHD, Quality.HD))
                }
                val recorder = Recorder.Builder()
                    .setQualitySelector(qualitySelector)
                    .build()
                val vc = VideoCapture.Builder(recorder)
                    .setTargetRotation(rotNow)
                    .build()
                videoCapture = vc

                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                val analyzer = ImageAnalysis.Builder()
                    .setTargetRotation(rotNow)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { ia ->
                        ia.setAnalyzer(analysisExecutor, EdgeFrameAnalyzer(onLiveMetrics, visionRouter))
                    }
                analysisUseCase = analyzer

                cameraProvider.unbindAll()
                val cam = try {
                    cameraHudNote = null
                    cameraProvider.bindToLifecycle(lifecycleOwner, selector, preview, vc, analyzer)
                } catch (_: IllegalArgumentException) {
                    cameraProvider.unbindAll()
                    cameraHudNote = "当前镜头已降级保障流畅录像"
                    cameraProvider.bindToLifecycle(lifecycleOwner, selector, preview, vc)
                }
                boundCamera = cam
                val zs = cam.cameraInfo.zoomState.value
                minZoomRatio = zs?.minZoomRatio ?: 1.0f
                maxZoomRatio = zs?.maxZoomRatio ?: 2.0f
                currentZoomRatio = 1.0f.coerceIn(minZoomRatio, maxZoomRatio)
                cam.cameraControl.setZoomRatio(currentZoomRatio)
            } catch (e: Exception) {
                cameraHudNote = "相机初始化异常：${e.message ?: "请检查相机是否被占用"}"
            }
        }
        future.addListener(listener, ContextCompat.getMainExecutor(context))
        onDispose { }
    }

    val latestThumb = clips.lastOrNull { it.thumbnailPath.isNotBlank() }?.thumbnailPath.orEmpty()
    val lockedSlot = slots.firstOrNull { it.id == lockedSlotId }
    val isRecording = activeRecording != null

    // 1) 幽灵叠影接镜：开启后提取上一镜（优先 lastCapturedClipId，否则最后一条有效素材）尾帧 Sobel 轮廓
    val matchCutTargetClip = remember(lastCapturedClipId, clips) {
        clips.firstOrNull { it.id == lastCapturedClipId && it.filePath.isNotBlank() }
            ?: clips.lastOrNull { it.filePath.isNotBlank() && it.mediaSourceType != com.cuelens.app.travelogue.TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
    }
    LaunchedEffect(matchCutState.enabled, matchCutTargetClip?.id, matchCutRefreshNonce) {
        if (!matchCutState.enabled) {
            matchCutOverlayBitmap = null
            matchCutExtraction = null
            matchCutState = matchCutState.copy(template = null, alignment = null, isLoading = false, errorMessage = null)
            return@LaunchedEffect
        }
        val clip = matchCutTargetClip
        if (clip == null) {
            matchCutOverlayBitmap = null
            matchCutExtraction = null
            matchCutState = matchCutState.copy(template = null, alignment = null, isLoading = false, errorMessage = null)
            return@LaunchedEffect
        }
        matchCutState = matchCutState.copy(isLoading = true, errorMessage = null)
        val extracted = MatchCutAndroidExtractor.extractFromClip(
            filePath = clip.filePath,
            durationMs = clip.durationMs,
            clipId = clip.id,
            label = "尾帧 #${clip.id}"
        )
        if (extracted == null) {
            matchCutOverlayBitmap = null
            matchCutExtraction = null
            matchCutState = matchCutState.copy(
                template = null,
                alignment = null,
                isLoading = false,
                errorMessage = "无法读取尾帧（请检查本地视频文件）"
            )
        } else {
            matchCutExtraction = extracted
            matchCutOverlayBitmap = MatchCutAndroidExtractor.renderOverlayBitmap(extracted, matchCutState.mode)
            matchCutState = matchCutState.copy(template = extracted.template, isLoading = false, errorMessage = null)
        }
    }
    LaunchedEffect(matchCutState.mode, matchCutExtraction) {
        val ext = matchCutExtraction ?: return@LaunchedEffect
        if (matchCutState.enabled) {
            matchCutOverlayBitmap = MatchCutAndroidExtractor.renderOverlayBitmap(ext, matchCutState.mode)
        }
    }
    LaunchedEffect(liveMetrics, matchCutState.enabled, matchCutState.template?.clipId) {
        val tpl = matchCutState.template ?: return@LaunchedEffect
        if (!matchCutState.enabled) return@LaunchedEffect
        val comp = liveMetrics.composition
        val alignment = MatchCutEngine.computeAlignment(
            template = tpl,
            currentSubjectCenterX = comp?.subjectCenterX ?: 0.5f,
            currentSubjectCenterY = comp?.subjectCenterY ?: 0.5f,
            currentCoverageRatio = comp?.subjectCoverage
        )
        matchCutState = matchCutState.copy(alignment = alignment)
    }

    // 3) 语速自适应贴镜提词器 2.0：随槽位/实时导演/缺口雷达同步脚本
    val currentPromptScript = lockedSlot?.guidance?.ifBlank { lockedSlot.title }
        ?: liveDirectorHint?.liveTip
        ?: gapRadar.radarMessage
    LaunchedEffect(currentPromptScript) {
        teleprompterController.loadScript(currentPromptScript)
        teleprompterState = teleprompterController.state
    }
    // 麦克风冲突诚实仲裁：口令监听/说场记/录像进行中/无权限时避免二次抢麦，自动回退匀速滚动并明示原因
    val teleprompterMicConflictReason = when {
        !hasAudioPerm -> "未授予录音权限"
        isListeningVoice -> "说场记占用麦克风"
        isRecording -> "录像采集音频中"
        voiceCommandEnabled && voiceModelReady -> "语音口令共享麦克风"
        else -> ""
    }
    LaunchedEffect(teleprompterMicConflictReason, teleprompterState.adaptiveEnabled, showTeleprompter) {
        if (!showTeleprompter) return@LaunchedEffect
        if (teleprompterState.adaptiveEnabled && teleprompterMicConflictReason.isNotBlank()) {
            teleprompterController.setSteadyFallback(true, teleprompterMicConflictReason)
        } else {
            teleprompterController.setSteadyFallback(false)
        }
        teleprompterState = teleprompterController.state
    }
    // 当自适应声控启用且无麦克风冲突时，使用 AudioRecord 16kHz 单声道计算真实归一化 RMS 驱动 VAD 启停
    LaunchedEffect(
        showTeleprompter,
        teleprompterState.adaptiveEnabled,
        teleprompterMicConflictReason,
        hasAudioPerm
    ) {
        if (!showTeleprompter || !teleprompterState.adaptiveEnabled || teleprompterMicConflictReason.isNotBlank() || !hasAudioPerm) {
            return@LaunchedEffect
        }
        withContext(Dispatchers.IO) {
            var recorder: AudioRecord? = null
            try {
                val sampleRate = 16_000
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                val bufSize = maxOf(minBuf, 2048)
                val ar = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
                if (ar.state != AudioRecord.STATE_INITIALIZED) {
                    ar.release()
                    withContext(Dispatchers.Main) {
                        teleprompterController.setSteadyFallback(true, "麦克风暂被占用")
                        teleprompterState = teleprompterController.state
                    }
                    return@withContext
                }
                recorder = ar
                ar.startRecording()
                val pcm = ShortArray(1024)
                while (isActive) {
                    val read = ar.read(pcm, 0, pcm.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        for (i in 0 until read) {
                            val s = pcm[i].toDouble()
                            sumSq += s * s
                        }
                        val rmsNorm = (sqrt(sumSq / read) / 32768.0).toFloat().coerceIn(0f, 1f)
                        val now = SystemClock.elapsedRealtime()
                        withContext(Dispatchers.Main) {
                            teleprompterController.onAudioRms(rmsNorm, now)
                            teleprompterState = teleprompterController.state
                        }
                    } else if (read < 0) {
                        withContext(Dispatchers.Main) {
                            teleprompterController.setSteadyFallback(true, "麦克风暂被占用")
                            teleprompterState = teleprompterController.state
                        }
                        break
                    }
                    delay(120L)
                }
            } catch (_: SecurityException) {
                withContext(Dispatchers.Main) {
                    teleprompterController.setSteadyFallback(true, "未授予录音权限")
                    teleprompterState = teleprompterController.state
                }
            } catch (_: Throwable) {
                withContext(Dispatchers.Main) {
                    teleprompterController.setSteadyFallback(true, "麦克风暂被占用")
                    teleprompterState = teleprompterController.state
                }
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
            }
        }
    }
    LaunchedEffect(showTeleprompter, teleprompterState.adaptiveEnabled, teleprompterState.usingSteadyFallback, teleprompterState.charsPerSecond) {
        if (!showTeleprompter) return@LaunchedEffect
        while (showTeleprompter) {
            delay(180L)
            teleprompterController.tick(deltaMs = 180L, nowMs = SystemClock.elapsedRealtime())
            teleprompterState = teleprompterController.state
        }
    }

    // 语音口令麦克风仲裁：任何时刻只让当前允许的一方采集（说场记 > 录像 > 待机口令），详见 VoiceCommandMicPolicy
    val recordingPending = isRecording != recordingStarted
    val voiceCommandMicMode = VoiceCommandMicPolicy.resolve(
        VoiceCommandMicInputs(
            switchEnabled = voiceCommandEnabled,
            lifecycleStarted = lifecycleStarted,
            hasAudioPermission = hasAudioPerm,
            modelReady = voiceModelReady,
            recordingActive = recordingStarted && isRecording,
            recordingPending = recordingPending,
            voiceNoteListening = isListeningVoice,
            sharedCaptureSupported = sharedCaptureSupported
        )
    )
    LaunchedEffect(voiceCommandMicMode) {
        voiceCommandListener.applyCaptureMode(voiceCommandMicMode.toCaptureMode())
    }

    // 取景教练开关：顶部工具栏图标胶囊与引导条「关闭」共用同一入口，并写入既有 cuelens_settings
    val toggleFramingCoach: () -> Unit = {
        val next = !showFramingCoach
        showFramingCoach = next
        cameraPrefs.edit().putBoolean(PREF_KEY_FRAMING_COACH, next).apply()
        if (!next) {
            framingCoachTracker.reset()
            framingCoachState = null
        }
    }

    // 取景教练随 ImageAnalysis 节流帧（约 250ms）驱动：仅当 tracker 判定需要刷新时更新 Compose 状态
    LaunchedEffect(liveMetrics, showFramingCoach, lockedSlotId, useFrontCamera) {
        if (!showFramingCoach) {
            framingCoachTracker.reset()
            if (framingCoachState != null) framingCoachState = null
            return@LaunchedEffect
        }
        val viewAspect = viewfinderSizeRef[1].takeIf { it > 0 }?.let { h ->
            viewfinderSizeRef[0].toFloat() / h
        } ?: 0f
        val input = FramingCoachInput(
            observation = liveMetrics.composition,
            inferredShotType = liveMetrics.inferredShotType,
            slotShotType = lockedSlot?.let { ShotType.fromNameSafe(it.shotType) },
            horizonTiltDeg = horizonTiltRef[0],
            viewAspectRatio = viewAspect,
            mirrorHorizontally = useFrontCamera
        )
        framingCoachTracker.process(SystemClock.elapsedRealtime(), input)?.let { framingCoachState = it }
    }

    // ✨ AI 配参：先展示建议卡，由用户一键应用 / 取消 / 恢复自动
    val requestAiAdvice: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        settingsBeforeAdvice = null
        aiAdviceState = AiAdviceUiState.Preparing
        aiAdviceRequest++
    }
    val applyAiAdvice: (AiCameraAdvice) -> Unit = { advice ->
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        settingsBeforeAdvice = proSettings
        proSettings = AiCameraAdviceEngine.applyAdvice(proSettings, advice).settings
        aiAdviceBanner = advice.reason
        aiAdviceState = null
        activeProControlTab = null
    }
    val cancelAiAdvice = {
        aiAdviceState = null
    }
    val resetAiAdviceToAuto = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        settingsBeforeAdvice = proSettings
        proSettings = AiCameraAdviceEngine.resetToAuto(proSettings).copy(enabled = true)
        aiAdviceBanner = "已恢复自动曝光 / 自动白平衡（AE · AWB）"
        aiAdviceState = null
        activeProControlTab = null
    }
    val undoAiAdvice = {
        settingsBeforeAdvice?.let { proSettings = it }
        settingsBeforeAdvice = null
        aiAdviceBanner = null
    }

    val triggerLiveAiCheck: (Boolean) -> Unit = { manual ->
        if (!isAnalyzingLiveScene) {
            val now = System.currentTimeMillis()
            val cooldownMs = if (manual) 1500L else 7000L
            if (now - lastLiveAiRequestMs >= cooldownMs) {
                val b64 = capturePreviewJpegBase64(previewView)
                if (b64 != null) {
                    lastLiveAiRequestMs = now
                    lastLiveAiShot = liveMetrics.inferredShotType
                    onAnalyzeLiveFrame(b64)
                }
            }
        }
    }

    LaunchedEffect(
        project.id,
        clips.size,
        liveMetrics.inferredShotType,
        vlmConfig.hasValidKey,
        vlmConfig.aiLiveDirectorEnabled,
        activeRecording == null
    ) {
        if (!vlmConfig.hasValidKey || !vlmConfig.aiLiveDirectorEnabled || activeRecording != null) return@LaunchedEffect
        val waitMs = if (lastLiveAiRequestMs == 0L) 2000L else 800L
        delay(waitMs)
        val shotChanged = lastLiveAiShot != liveMetrics.inferredShotType
        val elapsed = System.currentTimeMillis() - lastLiveAiRequestMs
        if (lastLiveAiRequestMs == 0L || (shotChanged && elapsed >= 6500L) || elapsed >= 12_000L) {
            triggerLiveAiCheck(false)
        }
    }

    val onToggleVoiceCue = {
        if (isListeningVoice) {
            voiceCueManager.stopListening()
            isListeningVoice = false
            voiceStatusHint = "已停止识别，可继续手动编辑场记"
        } else {
            // 说场记优先：先停止语音口令采集并等待 AudioRecord 释放，再把麦克风交给「说场记」
            //（系统 SpeechRecognizer 属于独立进程，若与口令采集同时进行会互相抢麦 / 收到静音）
            voiceCommandListener.suspendCapture()
            isListeningVoice = true
            voiceEngineLabel = null
            voiceStatusHint = "正在听取你的现场感受..."
            voiceCueManager.startListening(
                onPartial = { partial -> pendingVoiceNote = partial },
                onResult = { finalText, engine ->
                    isListeningVoice = false
                    voiceEngineLabel = engine
                    pendingVoiceNote = finalText
                    voiceStatusHint = "识别完成 · $engine，可点击修正"
                    lastCapturedClipId?.let { cid -> onAttachVoiceNote(cid, finalText) }
                },
                onError = { err ->
                    isListeningVoice = false
                    voiceStatusHint = err
                    showNoteDialog = true
                },
                onEngine = { engine ->
                    voiceEngineLabel = engine
                    voiceStatusHint = if (engine == "端侧离线") {
                        "系统识别不可用/已结束，正在端侧离线识别（约 12 秒）..."
                    } else {
                        "系统识别中，请说一句现场感受..."
                    }
                }
            )
        }
    }

    val onToggleShutter = {
        val vc = videoCapture
        if (vc != null) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (isRecording) {
                // 停录前先释放口令采集，避免与录像收尾争用麦克风；Finalize 后由仲裁自动恢复待机监听
                voiceCommandListener.suspendCapture()
                activeRecording?.stop()
                activeRecording = null
            } else {
                val dir = File(context.filesDir, "clips").apply { if (!exists()) mkdirs() }
                val outFile = File(dir, "clip_${System.currentTimeMillis()}.mp4")
                val outputOptions = FileOutputOptions.Builder(outFile).build()
                recordingStartMs = System.currentTimeMillis()
                activeBookmarks.clear()
                recordingStarted = false
                // 起录前先释放口令采集，保证 CameraX 录像音频链路先拿到麦克风；
                // 收到 Start 事件后仲裁切到 LISTENING_SHARED，用独立 16kHz 采集与录像同应用共享麦克风
                voiceCommandListener.suspendCapture()
                val pending = vc.output
                    .prepareRecording(context, outputOptions)
                    .let { p -> if (hasAudioPerm) p.withAudioEnabled() else p }
                activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
                    if (event is VideoRecordEvent.Start) {
                        recordingStarted = true
                    }
                    if (event is VideoRecordEvent.Finalize) {
                        recordingStarted = false
                        val duration = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(1000L)
                        if (!event.hasError()) {
                            val noteSnapshot = pendingVoiceNote
                            val bmJson = AudioBeatDetector.encodeLongListJson(activeBookmarks.toList())
                            onClipSaved(outFile.absolutePath, duration, noteSnapshot, bmJson)
                            pendingVoiceNote = ""
                            activeBookmarks.clear()
                            voiceStatusHint = "已保存片段！点「说场记」或继续拍下一镜"
                        } else {
                            cameraHudNote = "录制失败 (code=${event.error})"
                        }
                        activeRecording = null
                    }
                }
            }
        }
    }

    // 平板取景器左下角的导入 / 语音场记横幅是否可见（引导条据此额外上移避让）
    val showTabletVoiceBanner = isTablet && (isImporting || pendingVoiceNote.isNotBlank() || voiceStatusHint != null)

    // 2) 蓝牙耳机耳语导演 & 音量/媒体键盲操控制器
    val latestBlindActionHandler = rememberUpdatedState<(Int) -> Boolean> { keyCode ->
        if (!earbudState.blindControlEnabled) return@rememberUpdatedState false
        val action = EarbudDirectorEngine.mapBlindKey(keyCode, isRecording = activeRecording != null)
            ?: return@rememberUpdatedState false
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        when (action) {
            EarbudBlindAction.TOGGLE_RECORDING -> onToggleShutter()
            EarbudBlindAction.MARK_HIGHLIGHT -> {
                if (activeRecording != null) {
                    val tMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(200L)
                    activeBookmarks.add(tMs)
                }
            }
            EarbudBlindAction.LOCK_NEXT_SLOT -> {
                val targetSlot = slots.firstOrNull { !it.isCompleted && it.id != lockedSlotId }
                    ?: slots.firstOrNull { it.id != lockedSlotId }
                onLockSlot(targetSlot?.id)
            }
            EarbudBlindAction.SPEAK_NEXT_GAP -> {
                val msg = gapRadar.nextSuggestedSlotTitle.ifBlank { gapRadar.radarMessage }
                // 由下方 earbudControllerRef 播报（若未接耳机则诚实拦截）
                voiceCueManager.speakHintThrottled(msg, enabled = earbudState.route.isPrivateEarbud)
            }
        }
        earbudState = earbudState.copy(lastBlindActionLabel = action.label)
        true
    }
    val earbudController = remember {
        EarbudHardwareController(
            context = context,
            onRouteChanged = { route -> earbudState = earbudState.copy(route = route) },
            onBlindKeyAction = { keyCode -> latestBlindActionHandler.value(keyCode) },
            onTtsReadyChanged = { ready -> earbudState = earbudState.copy(ttsReady = ready) }
        )
    }
    LaunchedEffect(vlmConfig.earphoneHintsEnabled, liveMetrics.stabilityScore) {
        val posture = EarbudDirectorEngine.classifyPosture(
            stabilityScore = liveMetrics.stabilityScore,
            motionScore = (100 - liveMetrics.stabilityScore).coerceIn(0, 100)
        )
        earbudState = earbudState.copy(
            enabled = vlmConfig.earphoneHintsEnabled,
            posture = posture
        )
    }
    LaunchedEffect(earbudState.blindControlEnabled) {
        earbudController.setMediaSessionActive(earbudState.blindControlEnabled)
        if (earbudState.blindControlEnabled) {
            onRegisterCameraKeyHandler { keyCode -> latestBlindActionHandler.value(keyCode) }
        } else {
            onRegisterCameraKeyHandler(null)
        }
    }
    LaunchedEffect(gapRadar.radarMessage, vlmConfig.earphoneHintsEnabled, earbudState.route) {
        if (!vlmConfig.earphoneHintsEnabled) return@LaunchedEffect
        val decision = earbudController.tryWhisper(
            message = gapRadar.radarMessage,
            posture = earbudState.posture,
            enabled = vlmConfig.earphoneHintsEnabled,
            earbudOnlyGuard = true,
            voiceCueActive = isListeningVoice,
            isRecording = isRecording
        )
        earbudState = earbudState.copy(
            lastWhisperText = if (decision.shouldSpeak) decision.text else earbudState.lastWhisperText,
            lastBlockedReason = if (decision.shouldSpeak) "" else decision.reason
        )
    }
    DisposableEffect(Unit) {
        onDispose {
            onRegisterCameraKeyHandler(null)
            earbudController.release()
        }
    }

    val viewfinderPane: @Composable (Modifier) -> Unit = { paneModifier ->
        Box(
            modifier = paneModifier
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF111318))
                .onSizeChanged {
                    viewfinderSizeRef[0] = it.width
                    viewfinderSizeRef[1] = it.height
                }
        ) {
            AndroidView(
                factory = {
                    previewView.apply {
                        setOnTouchListener { _, event ->
                            if (event.action == MotionEvent.ACTION_UP) {
                                val point = meteringPointFactory.createPoint(event.x, event.y)
                                val action = FocusMeteringAction.Builder(point).build()
                                boundCamera?.cameraControl?.startFocusAndMetering(action)
                                focusRingPoint = Offset(event.x, event.y)
                                performClick()
                            }
                            true
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // 电影专业模式实时影调预览叠加层 & Log 灰片监看
            if (proSettings.enabled && proSettings.logFlatPreview) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF94A3B8).copy(alpha = 0.22f))
                )
            }
            if (proSettings.enabled && proSettings.previewLut != ColorLutPreset.ORIGINAL) {
                val (tintHex, tintAlpha) = ProCameraController.lutOverlayTint(proSettings.previewLut)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(tintHex).copy(alpha = tintAlpha))
                )
            }

            // 电影专业模式：斑马纹过曝警示 & 峰值锐度提示框
            if (proSettings.enabled && proSettings.showZebra && liveMetrics.overexposedRatio > 0.08f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(2.dp, Color(0xCCEF4444), RoundedCornerShape(24.dp))
                )
            }

            // 幽灵叠影接镜叠加层（尾帧 Sobel 线稿 / 半透重影）
            if (matchCutState.enabled && matchCutOverlayBitmap != null) {
                GhostMatchCutOverlay(
                    bitmap = matchCutOverlayBitmap,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 伪色曝光监看覆盖层（纯端侧 IRE 分区着色，非生成）
            if (falseColorEnabled && falseColorBitmap != null) {
                GhostMatchCutOverlay(
                    bitmap = falseColorBitmap,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 三分法九宫格 + 动态水平仪 + 对焦环 + 电影画幅安全框
            val levelEmeraldColor = CueColors.AccentEmerald
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (proSettings.enabled && proSettings.frameGuide != CinemaFrameGuide.OFF) {
                    val targetAr = proSettings.frameGuide.aspectRatio
                    val viewAr = size.width / size.height.coerceAtLeast(1f)
                    val maskColor = Color.Black.copy(alpha = 0.42f)
                    if (targetAr > viewAr) {
                        val guideH = (size.width / targetAr).coerceAtMost(size.height)
                        val barH = (size.height - guideH) / 2f
                        drawRect(maskColor, Offset.Zero, androidx.compose.ui.geometry.Size(size.width, barH))
                        drawRect(maskColor, Offset(0f, size.height - barH), androidx.compose.ui.geometry.Size(size.width, barH))
                        drawRect(
                            Color.White.copy(alpha = 0.55f),
                            Offset(0f, barH),
                            androidx.compose.ui.geometry.Size(size.width, guideH),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f)
                        )
                    } else if (targetAr > 0f) {
                        val guideW = (size.height * targetAr).coerceAtMost(size.width)
                        val barW = (size.width - guideW) / 2f
                        drawRect(maskColor, Offset.Zero, androidx.compose.ui.geometry.Size(barW, size.height))
                        drawRect(maskColor, Offset(size.width - barW, 0f), androidx.compose.ui.geometry.Size(barW, size.height))
                        drawRect(
                            Color.White.copy(alpha = 0.55f),
                            Offset(barW, 0f),
                            androidx.compose.ui.geometry.Size(guideW, size.height),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f)
                        )
                    }
                }
                if (showGridAndLevel) {
                    val gridColor = Color.White.copy(alpha = 0.25f)
                    val w3 = size.width / 3f
                    val h3 = size.height / 3f
                    drawLine(gridColor, Offset(w3, 0f), Offset(w3, size.height), strokeWidth = 1.2f)
                    drawLine(gridColor, Offset(w3 * 2f, 0f), Offset(w3 * 2f, size.height), strokeWidth = 1.2f)
                    drawLine(gridColor, Offset(0f, h3), Offset(size.width, h3), strokeWidth = 1.2f)
                    drawLine(gridColor, Offset(0f, h3 * 2f), Offset(size.width, h3 * 2f), strokeWidth = 1.2f)

                    val center = Offset(size.width / 2f, size.height / 2f)
                    val isLevel = abs(horizonAngleDeg) <= 2.5f
                    val levelColor = if (isLevel) levelEmeraldColor else Color.White
                    drawLine(Color.White.copy(alpha = 0.40f), Offset(center.x - 54f, center.y), Offset(center.x - 24f, center.y), strokeWidth = 2f)
                    drawLine(Color.White.copy(alpha = 0.40f), Offset(center.x + 24f, center.y), Offset(center.x + 54f, center.y), strokeWidth = 2f)
                    rotate(degrees = -horizonAngleDeg.coerceIn(-35f, 35f), pivot = center) {
                        drawLine(levelColor, Offset(center.x - 40f, center.y), Offset(center.x + 40f, center.y), strokeWidth = 3f)
                    }
                }

                // AI 取景教练 2.0：主体角框 / 三分线目标圈与移动箭头 / 贴边括角 / 倾斜旋转箭头
                if (showFramingCoach) {
                    framingCoachState?.let { coachState -> drawFramingCoachGuides(coachState) }
                }

                focusRingPoint?.let { pt ->
                    drawCircle(
                        color = Color.White,
                        radius = 48f,
                        center = pt,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f)
                    )
                }
            }

            // 顶部悬浮纯白高对比胶囊 HUD
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 10.dp)
                    .align(Alignment.TopCenter),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 贴镜位置：放在最靠近前置镜头的顶部边缘，减少口播眼神偏移
                AnimatedVisibility(visible = showTeleprompter && teleprompterState.placement == TeleprompterPlacement.EYE_LINE_TOP) {
                    EyeLineTeleprompterCard(
                        state = teleprompterState,
                        onToggleAdaptive = {
                            teleprompterController.setAdaptiveEnabled(!teleprompterState.adaptiveEnabled)
                            teleprompterState = teleprompterController.state
                        },
                        onTogglePlacement = {
                            val next = if (teleprompterState.placement == TeleprompterPlacement.EYE_LINE_TOP) {
                                TeleprompterPlacement.FLOATING_COMPACT
                            } else {
                                TeleprompterPlacement.EYE_LINE_TOP
                            }
                            teleprompterController.setPlacement(next)
                            teleprompterState = teleprompterController.state
                        },
                        onStepBack = {
                            teleprompterController.stepBackLine()
                            teleprompterState = teleprompterController.state
                        },
                        onReset = {
                            teleprompterController.reset()
                            teleprompterState = teleprompterController.state
                        },
                        onCycleSpeed = {
                            val nextCps = when {
                                teleprompterState.charsPerSecond < 3.5f -> 4.2f
                                teleprompterState.charsPerSecond < 5.0f -> 5.8f
                                else -> 3.0f
                            }
                            teleprompterController.setSpeed(nextCps)
                            teleprompterState = teleprompterController.state
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StudioPill(
                        onClick = onGoProjects,
                        containerColor = CueColors.HudSurface,
                        borderColor = CueColors.BorderHairline,
                        horizontalPadding = 10.dp,
                        verticalPadding = 10.dp
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                            tint = CueColors.InkPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    StudioCard(
                        modifier = Modifier.weight(1f),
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
                        onClick = { slotsExpanded = !slotsExpanded }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val badgeText = when {
                                lockedSlot != null -> "锁定：${lockedSlot.title}"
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
                                onClick = { triggerLiveAiCheck(true) },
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("下一条缺口建议", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary, modifier = Modifier.weight(1f))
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

                    // 3×2 对称开关组：AI 看图 / 耳机提示 / 提词器；网格与水平仪 / 取景教练 / 幽灵叠影 + 简洁/展开切换
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
                        StudioPill(
                            onClick = {
                                val next = !hudCompactMode
                                hudCompactMode = next
                                cameraPrefs.edit().putBoolean("camera_hud_compact_mode", next).apply()
                            },
                            containerColor = if (hudCompactMode) CueColors.InkPrimary else CueColors.HudSurface,
                            borderColor = CueColors.BorderHairline,
                            horizontalPadding = 9.dp,
                            verticalPadding = 3.dp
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
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioPill(
                                onClick = { onToggleLiveDirector(!vlmConfig.aiLiveDirectorEnabled) },
                                containerColor = if (vlmConfig.aiLiveDirectorEnabled && vlmConfig.hasValidKey) {
                                    CueColors.AccentBlue
                                } else {
                                    CueColors.HudSurface
                                },
                                borderColor = CueColors.BorderHairline,
                                horizontalPadding = 9.dp,
                                verticalPadding = 9.dp
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = "AI 实时看图",
                                    tint = if (vlmConfig.aiLiveDirectorEnabled && vlmConfig.hasValidKey) Color.White else CueColors.InkPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            StudioPill(
                                onClick = { onToggleEarphoneHints(!vlmConfig.earphoneHintsEnabled) },
                                containerColor = if (vlmConfig.earphoneHintsEnabled) CueColors.AccentBlue else CueColors.HudSurface,
                                borderColor = CueColors.BorderHairline,
                                horizontalPadding = 9.dp,
                                verticalPadding = 9.dp
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Headphones,
                                    contentDescription = "耳机提示",
                                    tint = if (vlmConfig.earphoneHintsEnabled) Color.White else CueColors.InkPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            StudioPill(
                                onClick = { showTeleprompter = !showTeleprompter },
                                containerColor = if (showTeleprompter) CueColors.AccentBlue else CueColors.HudSurface,
                                borderColor = CueColors.BorderHairline,
                                horizontalPadding = 9.dp,
                                verticalPadding = 9.dp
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
                                onClick = { showGridAndLevel = !showGridAndLevel },
                                containerColor = if (showGridAndLevel) CueColors.InkPrimary else CueColors.HudSurface,
                                borderColor = CueColors.BorderHairline,
                                horizontalPadding = 9.dp,
                                verticalPadding = 9.dp
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.GridOn,
                                    contentDescription = "网格与水平仪",
                                    tint = if (showGridAndLevel) CueColors.OnInkPrimary else CueColors.InkPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            StudioPill(
                                onClick = { toggleFramingCoach() },
                                containerColor = if (showFramingCoach) CueColors.InkPrimary else CueColors.HudSurface,
                                borderColor = CueColors.BorderHairline,
                                horizontalPadding = 9.dp,
                                verticalPadding = 9.dp
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CenterFocusStrong,
                                    contentDescription = if (showFramingCoach) "关闭取景教练" else "开启取景教练",
                                    tint = if (showFramingCoach) CueColors.OnInkPrimary else CueColors.InkPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            StudioPill(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    matchCutState = matchCutState.copy(enabled = !matchCutState.enabled)
                                },
                                containerColor = if (matchCutState.enabled) Color(0xFF0EA5E9) else CueColors.HudSurface,
                                borderColor = CueColors.BorderHairline,
                                horizontalPadding = 9.dp,
                                verticalPadding = 9.dp
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Layers,
                                    contentDescription = if (matchCutState.enabled) "关闭接镜叠影" else "开启接镜叠影",
                                    tint = if (matchCutState.enabled) Color.White else CueColors.InkPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = slotsExpanded) {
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
                            val aiMatched = liveDirectorHint?.matchedSlotTitle == slot.title
                            val bg = when {
                                isLocked -> CueColors.InkPrimary
                                aiMatched -> CueColors.AccentBlueSoft
                                slot.isCompleted -> CueColors.AccentEmeraldSoft
                                else -> CueColors.HudSurface
                            }
                            val fg = when {
                                isLocked -> CueColors.OnInkPrimary
                                aiMatched -> CueColors.AccentBlue
                                slot.isCompleted -> CueColors.AccentEmerald
                                else -> CueColors.InkPrimary
                            }
                            StudioPill(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onLockSlot(slot.id)
                                },
                                containerColor = bg,
                                borderColor = CueColors.BorderHairline,
                                horizontalPadding = 10.dp,
                                verticalPadding = 6.dp
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (slot.isCompleted && !isLocked) {
                                        Icon(
                                            Icons.Outlined.CheckCircle,
                                            contentDescription = null,
                                            tint = CueColors.AccentEmerald,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                    }
                                    Text(
                                        text = "${slot.title}(${ShotType.fromNameSafe(slot.shotType).label.substringBefore("/")})",
                                        fontSize = 11.sp,
                                        color = fg,
                                        fontWeight = if (isLocked) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                // 端侧遥测微胶囊 + REC 计时
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StudioCard(
                        cornerRadius = 14.dp,
                        containerColor = CueColors.HudSurface,
                        contentPadding = 8.dp,
                        onClick = { telemetryExpanded = !telemetryExpanded }
                    ) {
                        Text(
                            text = buildString {
                                append("${liveMetrics.inferredShotType.label} · 清晰${liveMetrics.sharpnessScore} · 稳${liveMetrics.stabilityScore}")
                                // 仅在自研 ONNX 模型实际给出结果时展示美观分与景别置信度；回退路径不显示，避免冒充模型输出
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

                    if (activeRecording != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            StudioPill(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val tMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(200L)
                                    activeBookmarks.add(tMs)
                                },
                                containerColor = CueColors.AccentAmberSoft,
                                borderColor = CueColors.AccentAmber,
                                horizontalPadding = 9.dp,
                                verticalPadding = 5.dp
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Star, contentDescription = "标高光", tint = CueColors.AccentAmber, modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = if (activeBookmarks.isEmpty()) "标高光" else "高光 ${activeBookmarks.size}",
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

                // 语音口令状态行：简洁视野下折叠收起，减少小屏取景遮挡
                AnimatedVisibility(visible = !hudCompactMode) {
                    VoiceCommandStatusRow(
                        enabled = voiceCommandEnabled,
                        mode = voiceCommandMicMode,
                        captureError = voiceCaptureError,
                        onToggle = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            // 重新开启时重置“录像共享麦克风不可用”标记，允许再次尝试（例如换用其他录音设备后）
                            if (!voiceCommandEnabled) {
                                sharedCaptureSupported = true
                                voiceCaptureError = null
                            }
                            onToggleVoiceCommand(!voiceCommandEnabled)
                        },
                        onOpenSettings = { showVoiceCommandDialog = true }
                    )
                }

                // 口令识别轻量反馈横幅：展示动作、口令、匹配方式、规则置信度与识别来源，自动消失
                AnimatedVisibility(visible = voiceCommandFeedback != null) {
                    voiceCommandFeedback?.let { feedback ->
                        VoiceCommandFeedbackBanner(feedback = feedback)
                    }
                }

                // 幽灵叠影接镜控制条（开启时显示模式切换与对齐分）
                AnimatedVisibility(visible = matchCutState.enabled) {
                    GhostMatchCutControlBar(
                        state = matchCutState,
                        onSelectMode = { mode -> matchCutState = matchCutState.copy(mode = mode) },
                        onRefreshLastClip = { matchCutRefreshNonce += 1 },
                        onClose = { matchCutState = matchCutState.copy(enabled = false) }
                    )
                }

                // 蓝牙耳机耳语导演 & 盲操状态条（开启耳机提示时展示真实路由与防外放拦截状态）
                AnimatedVisibility(visible = vlmConfig.earphoneHintsEnabled) {
                    EarbudDirectorStatusBar(
                        state = earbudState,
                        isRecording = isRecording,
                        onToggleBlindControl = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            earbudState = earbudState.copy(
                                blindControlEnabled = !earbudState.blindControlEnabled,
                                lastBlindActionLabel = ""
                            )
                        },
                        onTestWhisper = {
                            val decision = earbudController.tryWhisper(
                                message = "耳机耳语通道正常，下一镜：${gapRadar.nextSuggestedSlotTitle}",
                                posture = earbudState.posture,
                                enabled = true,
                                earbudOnlyGuard = true,
                                voiceCueActive = isListeningVoice,
                                isRecording = isRecording,
                                forceBypassCooldown = true
                            )
                            earbudState = earbudState.copy(
                                lastWhisperText = if (decision.shouldSpeak) decision.text else earbudState.lastWhisperText,
                                lastBlockedReason = if (decision.shouldSpeak) "" else decision.reason
                            )
                        }
                    )
                }

                // 现场悬浮提词器 2.0（仅在用户切换为「紧凑悬浮」位置时在此展示；默认「贴近镜头」置顶）
                AnimatedVisibility(visible = showTeleprompter && teleprompterState.placement == TeleprompterPlacement.FLOATING_COMPACT) {
                    EyeLineTeleprompterCard(
                        state = teleprompterState,
                        onToggleAdaptive = {
                            teleprompterController.setAdaptiveEnabled(!teleprompterState.adaptiveEnabled)
                            teleprompterState = teleprompterController.state
                        },
                        onTogglePlacement = {
                            teleprompterController.setPlacement(TeleprompterPlacement.EYE_LINE_TOP)
                            teleprompterState = teleprompterController.state
                        },
                        onStepBack = {
                            teleprompterController.stepBackLine()
                            teleprompterState = teleprompterController.state
                        },
                        onReset = {
                            teleprompterController.reset()
                            teleprompterState = teleprompterController.state
                        },
                        onCycleSpeed = {
                            val nextCps = when {
                                teleprompterState.charsPerSecond < 3.5f -> 4.2f
                                teleprompterState.charsPerSecond < 5.0f -> 5.8f
                                else -> 3.0f
                            }
                            teleprompterController.setSpeed(nextCps)
                            teleprompterState = teleprompterController.state
                        }
                    )
                }

                // 开拍前 1 秒防翻车体检 + 迷你实时直方图 / 伪色开关 + 定格/延时切换
                LaunchedEffect(falseColorEnabled) {
                    if (!falseColorEnabled) {
                        falseColorBitmap = null
                        return@LaunchedEffect
                    }
                    while (falseColorEnabled) {
                        val raw = runCatching { previewView.bitmap }.getOrNull()
                        if (raw != null && !raw.isRecycled) {
                            val mapped = withContext(Dispatchers.Default) {
                                val sw = 72
                                val sh = (raw.height * sw / raw.width.coerceAtLeast(1)).coerceIn(48, 128)
                                val small = Bitmap.createScaledBitmap(raw, sw, sh, false)
                                val px = IntArray(sw * sh)
                                small.getPixels(px, 0, sw, 0, 0, sw, sh)
                                for (i in px.indices) {
                                    val c = px[i]
                                    val luma = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
                                    px[i] = com.cuelens.app.camera.ExposureMonitorEngine.classifyLuma(luma).argb
                                }
                                small.setPixels(px, 0, sw, 0, 0, sw, sh)
                                small
                            }
                            falseColorBitmap = mapped
                        }
                        delay(420L)
                    }
                }
                val preRollBattery = remember(recordingElapsedSec, clips.size) {
                    val intent = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
                    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
                    if (level >= 0) (level * 100 / scale) else -1
                }
                val preRollThermal = remember(recordingElapsedSec, clips.size) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                        runCatching { pm?.currentThermalStatus ?: 0 }.getOrDefault(0)
                    } else 0
                }
                val preRollReport = remember(preRollBattery, preRollThermal, storageSummary.second, liveMetrics.sharpnessScore, liveMetrics.stabilityScore) {
                    PreRollCheckEngine.evaluate(
                        batteryPercent = preRollBattery,
                        thermalStatus = preRollThermal,
                        freeStorageGb = storageSummary.second.toFloat(),
                        sharpnessScore = liveMetrics.sharpnessScore,
                        stabilityScore = liveMetrics.stabilityScore
                    )
                }
                // 定格 / 延时真实抓帧与 MP4 合成协程
                LaunchedEffect(timelapseCaptureNonce) {
                    if (timelapseCaptureNonce == 0) return@LaunchedEffect
                    val bmp = runCatching { previewView.bitmap }.getOrNull()
                    if (bmp == null) {
                        timelapseState = timelapseState.copy(statusMessage = "未取到预览画面，请稍后重试")
                        return@LaunchedEffect
                    }
                    val saved = TimelapseEncoder.saveFrameJpeg(timelapseDir, timelapseFrames.size + 1, bmp)
                    if (saved != null) {
                        timelapseFrames.add(saved)
                        timelapseState = timelapseState.copy(
                            capturedFrames = timelapseFrames.size,
                            statusMessage = ""
                        )
                    } else {
                        timelapseState = timelapseState.copy(statusMessage = "保存帧失败，请检查存储空间")
                    }
                }
                LaunchedEffect(timelapseAutoRunning, timelapseState.mode, showTimelapseBar) {
                    if (!timelapseAutoRunning || !showTimelapseBar || timelapseState.mode == CaptureTimelapseMode.STOP_MOTION) {
                        return@LaunchedEffect
                    }
                    val interval = timelapseState.mode.defaultIntervalMs.coerceAtLeast(1_000L)
                    while (timelapseAutoRunning && showTimelapseBar) {
                        timelapseCaptureNonce += 1
                        delay(interval)
                    }
                }
                LaunchedEffect(timelapseEncodeNonce) {
                    if (timelapseEncodeNonce == 0 || timelapseFrames.size < 2) return@LaunchedEffect
                    timelapseAutoRunning = false
                    timelapseState = timelapseState.copy(isEncoding = true, statusMessage = "")
                    val clipsDir = File(context.filesDir, "clips").apply { mkdirs() }
                    val outFile = File(clipsDir, "timelapse_${System.currentTimeMillis()}.mp4")
                    val encoded = TimelapseEncoder.encodeFramesToMp4(
                        frameFiles = timelapseFrames.toList(),
                        outFile = outFile,
                        fps = timelapseState.mode.targetFps
                    )
                    if (encoded != null) {
                        val (mp4, durMs) = encoded
                        onClipSaved(mp4.absolutePath, durMs, "${timelapseState.mode.label}合成（${timelapseFrames.size}帧）", "[]")
                        TimelapseEncoder.clearFrames(timelapseDir)
                        timelapseFrames.clear()
                        timelapseState = timelapseState.copy(
                            capturedFrames = 0,
                            isEncoding = false,
                            statusMessage = "已合成 MP4 并加入项目"
                        )
                    } else {
                        timelapseState = timelapseState.copy(
                            isEncoding = false,
                            statusMessage = "合成失败，请重试或减少帧数"
                        )
                    }
                }

                AnimatedVisibility(visible = !hudCompactMode) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                                PreRollCheckStrip(report = preRollReport)
                                if (falseColorEnabled) {
                                    FalseColorLegendBar()
                                } else {
                                    StudioPill(
                                        onClick = { showTimelapseBar = !showTimelapseBar },
                                        containerColor = if (showTimelapseBar) CueColors.AccentBlue else Color(0xB80F172A),
                                        horizontalPadding = 8.dp,
                                        verticalPadding = 3.dp,
                                        cornerRadius = 8.dp
                                    ) {
                                        Text(
                                            text = if (showTimelapseBar) "收起定格/延时" else "定格/延时拍",
                                            fontSize = 9.sp,
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                            MiniLumaHistogramHud(
                                bins = liveMetrics.lumaHistogram,
                                falseColorEnabled = falseColorEnabled,
                                onToggleFalseColor = { falseColorEnabled = !falseColorEnabled }
                            )
                        }
                        AnimatedVisibility(visible = showTimelapseBar) {
                            TimelapseModeBar(
                                state = timelapseState,
                                autoRunning = timelapseAutoRunning,
                                onSelectMode = { mode ->
                                    timelapseAutoRunning = false
                                    timelapseState = timelapseState.copy(mode = mode, statusMessage = "")
                                },
                                onCaptureFrame = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    timelapseCaptureNonce += 1
                                },
                                onToggleAuto = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    timelapseAutoRunning = !timelapseAutoRunning
                                },
                                onEncodeToClip = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    timelapseEncodeNonce += 1
                                },
                                onReset = {
                                    timelapseAutoRunning = false
                                    TimelapseEncoder.clearFrames(timelapseDir)
                                    timelapseFrames.clear()
                                    timelapseState = timelapseState.copy(capturedFrames = 0, statusMessage = "")
                                }
                            )
                        }
                        // 电影级专业相机切换栏 & 专业状态 HUD（随拍 / 电影专业 + L/R 电平 + 编码存储）
                        ProCinemaTopHudBar(
                    proSettings = proSettings,
                    liveMetrics = liveMetrics,
                    isRecording = isRecording,
                    vuTick = vuTick,
                    storageMin = storageSummary.first,
                    storageGb = storageSummary.second,
                    onToggleProMode = { enabled ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        proSettings = proSettings.copy(enabled = enabled)
                        if (!enabled) {
                            activeProControlTab = null
                            aiAdviceBanner = null
                            aiAdviceState = null
                        }
                    },
                    onCycleLutPreview = {
                        val allLuts = ColorLutPreset.entries
                        val nextIdx = (allLuts.indexOf(proSettings.previewLut) + 1) % allLuts.size
                        proSettings = proSettings.copy(enabled = true, previewLut = allLuts[nextIdx])
                    },
                    onRunAiCameraAdvice = requestAiAdvice
                )
                    }
                }

                AnimatedVisibility(visible = aiAdviceBanner != null && proSettings.enabled && aiAdviceState == null) {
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
                                    text = "AI 配参已生效：${aiAdviceBanner.orEmpty()}",
                                    fontSize = 10.sp,
                                    color = Color(0xFF93C5FD),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (settingsBeforeAdvice != null) {
                                Text(
                                    text = "撤销",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFFBBF24),
                                    modifier = Modifier
                                        .clickable { undoAiAdvice() }
                                        .padding(start = 8.dp)
                                )
                            }
                            Text(
                                text = "关闭",
                                fontSize = 10.sp,
                                color = Color.White.copy(alpha = 0.7f),
                                modifier = Modifier
                                    .clickable { aiAdviceBanner = null }
                                    .padding(start = 8.dp)
                            )
                        }
                    }
                }
            }

            // 变焦倍率悬浮胶囊 / 电影专业模式底部参数控制台（放在取景框底部）
            val zoomPresets = remember(minZoomRatio, maxZoomRatio) {
                listOf(0.6f, 1.0f, 2.0f).filter { it >= minZoomRatio - 0.05f && it <= maxZoomRatio + 0.05f }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { bottomDockHeightPx = it.height }
            ) {
                if (proSettings.enabled) {
                    ProCinemaBottomConsole(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        proSettings = proSettings,
                        activeTab = activeProControlTab,
                        minZoomRatio = minZoomRatio,
                        maxZoomRatio = maxZoomRatio,
                        useFrontCamera = useFrontCamera,
                        onSelectFocalZoom = { label, ratio ->
                            val clamped = ratio.coerceIn(minZoomRatio, maxZoomRatio)
                            currentZoomRatio = clamped
                            boundCamera?.cameraControl?.setZoomRatio(clamped)
                            proSettings = proSettings.copy(focalMmLabel = label)
                        },
                        onSelectTab = { tab ->
                            activeProControlTab = if (activeProControlTab == tab) null else tab
                        },
                        onUpdateSettings = { updated ->
                            proSettings = updated
                        },
                        onRunAiCameraAdvice = requestAiAdvice
                    )
                } else if (zoomPresets.isNotEmpty() && !useFrontCamera) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        zoomPresets.forEach { targetZoom ->
                            val clamped = targetZoom.coerceIn(minZoomRatio, maxZoomRatio)
                            val active = abs(currentZoomRatio - clamped) < 0.12f
                            StudioPill(
                                onClick = {
                                    currentZoomRatio = clamped
                                    boundCamera?.cameraControl?.setZoomRatio(clamped)
                                },
                                containerColor = if (active) CueColors.InkPrimary else CueColors.HudSurface,
                                borderColor = CueColors.BorderHairline,
                                horizontalPadding = 11.dp,
                                verticalPadding = 5.dp
                            ) {
                                Text(
                                    text = if (targetZoom == 1.0f) "1x" else "${targetZoom}x",
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // AI 取景教练 2.0 引导条：浮在底部控制区上方（按底部控制区实测高度动态避让），不遮挡缩放胶囊 / 专业参数台
            if (showFramingCoach) {
                framingCoachState?.let { coachState ->
                    val dockHeightDp = with(LocalDensity.current) { bottomDockHeightPx.toDp() }
                    // 平板取景器左下角有导入 / 语音场记横幅时再上移约 112dp，避免两块浮层相邻重叠
                    val voiceBannerOffset = if (showTabletVoiceBanner) 112.dp else 0.dp
                    FramingCoachBar(
                        state = coachState,
                        onDisable = { toggleFramingCoach() },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = 12.dp,
                                end = 12.dp,
                                bottom = dockHeightDp + 10.dp + voiceBannerOffset
                            )
                    )
                }
            }

            // ✨ 配参建议卡：基于时间窗画面证据，逐项 before → after + 数值化依据；应用前不改动任何参数
            aiAdviceState?.let { adviceState ->
                AiCameraAdviceOverlay(
                    state = adviceState,
                    sampleCount = aiMetricsWindow.size,
                    onApply = { advice -> applyAiAdvice(advice) },
                    onCancel = cancelAiAdvice,
                    onResetAuto = resetAiAdviceToAuto,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (showTabletVoiceBanner) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .widthIn(max = 340.dp)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isImporting) {
                        StudioPill(onClick = {}, containerColor = CueColors.AccentBlueSoft, borderColor = CueColors.AccentBlue.copy(alpha = 0.3f), horizontalPadding = 10.dp, verticalPadding = 6.dp) {
                            Text("正在导入并运行端侧画质评分...", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.AccentBlue)
                        }
                    }
                    if (pendingVoiceNote.isNotBlank() || voiceStatusHint != null) {
                        CameraVoiceNoteBanner(
                            text = pendingVoiceNote.ifBlank { voiceStatusHint.orEmpty() },
                            engineLabel = voiceEngineLabel,
                            onClick = { showNoteDialog = true }
                        )
                    }
                }
            }
        }
    }

    if (isTablet) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(CueColors.CardSurface)
        ) {
            viewfinderPane(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(start = 14.dp, top = 12.dp, bottom = 12.dp)
            )

            // 平板右侧 136dp 拇指操控台（竖向排列，避免横屏大平板双手抓握够不到底栏）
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
                        clipsCount = clips.size,
                        onGoEdit = onGoEdit
                    )
                    CameraImportButton(
                        onClick = { launchSafeGalleryPicker() }
                    )
                }

                CameraShutterButton(
                    isRecording = isRecording,
                    onClick = onToggleShutter
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CameraVoiceCueButton(
                        isListeningVoice = isListeningVoice,
                        onToggle = onToggleVoiceCue,
                        onEditNote = { showNoteDialog = true }
                    )
                    CameraFlipButton(
                        onClick = { if (activeRecording == null) useFrontCamera = !useFrontCamera }
                    )
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(CueColors.CardSurface)
        ) {
            viewfinderPane(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )

            // 底部极简摄影控制台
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
                        onClick = { showNoteDialog = true }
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
                        onEditNote = { showNoteDialog = true }
                    )
                    CameraFlipButton(
                        onClick = { if (activeRecording == null) useFrontCamera = !useFrontCamera }
                    )
                    CameraShutterButton(
                        isRecording = isRecording,
                        onClick = onToggleShutter
                    )
                    CameraImportButton(
                        onClick = { launchSafeGalleryPicker() }
                    )
                    CameraGoEditThumb(
                        latestThumb = latestThumb,
                        clipsCount = clips.size,
                        onGoEdit = onGoEdit
                    )
                }
            }
        }
    }

    if (showNoteDialog) {
        // 对话框打开期间持续到达的 partial 结果不覆盖用户已经手动输入的内容。
        var draft by remember { mutableStateOf(pendingVoiceNote) }
        val sourceStatus = if (voiceEngineLabel == "端侧离线") CueStatus.SUCCESS else CueStatus.INFO
        CueAlertDialog(
            onDismissRequest = { showNoteDialog = false },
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
                    onClick = {
                        pendingVoiceNote = draft.trim()
                        if (draft.isNotBlank()) {
                            lastCapturedClipId?.let { cid -> onAttachVoiceNote(cid, draft.trim()) }
                        }
                        voiceStatusHint = null
                        showNoteDialog = false
                    }
                )
            },
            dismissButton = {
                CueTextAction(text = "取消", onClick = { showNoteDialog = false }, status = CueStatus.NEUTRAL)
            }
        )
    }

    if (showVoiceCommandDialog) {
        VoiceCommandSettingsDialog(
            enabled = voiceCommandEnabled,
            config = voiceCommandConfig,
            onToggleEnabled = { enabled ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onToggleVoiceCommand(enabled)
            },
            onSaveKeywords = { highlight, lock ->
                val sanitizedHighlight = VoiceCommandConfig(highlightKeywords = highlight).sanitized().highlightKeywords
                val sanitizedLock = VoiceCommandConfig(lockSlotKeywords = lock).sanitized().lockSlotKeywords
                voiceHighlightKeywords = sanitizedHighlight
                voiceLockKeywords = sanitizedLock
                VoiceCommandPreferences.saveKeywords(context, sanitizedHighlight, sanitizedLock)
                showVoiceCommandFeedback(
                    title = "语音口令设置已保存",
                    detail = "高光口令 ${sanitizedHighlight.size} 个词 · 锁定口令 ${sanitizedLock.size} 个词 · 关键词保存在本机，离线生效",
                    tone = VoiceCommandFeedbackTone.INFO,
                    durationMs = 2_200L
                )
            },
            onDismiss = { showVoiceCommandDialog = false }
        )
    }
}

/** 语音口令轻提示音（仅在非录像状态调用；录像中不发声，避免把提示音录进原声）。 */
private fun playVoiceCommandBeep() {
    runCatching {
        val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 45)
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { tone.release() } }, 240L)
    }
}

/** 场记横幅：识别来源标签（系统识别 / 端侧离线）+ 识别文本，整卡可点击打开修正弹窗。 */
@Composable
private fun CameraVoiceNoteBanner(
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
private fun CameraVoiceCueButton(
    isListeningVoice: Boolean,
    onToggle: () -> Unit,
    onEditNote: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        StudioPill(
            onClick = onToggle,
            containerColor = if (isListeningVoice) CueColors.AccentBlue else CueColors.SurfaceMuted,
            horizontalPadding = 13.dp,
            verticalPadding = 13.dp
        ) {
            Icon(
                imageVector = Icons.Outlined.Mic,
                contentDescription = "说场记",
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
private fun CameraFlipButton(onClick: () -> Unit) {
    StudioPill(
        onClick = onClick,
        containerColor = CueColors.SurfaceMuted,
        horizontalPadding = 14.dp,
        verticalPadding = 14.dp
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
private fun CameraShutterButton(
    isRecording: Boolean,
    onClick: () -> Unit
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
    val ringScale by animateFloatAsState(
        targetValue = if (isRecording) 1.06f else 1f,
        label = "shutterRing"
    )

    Box(
        modifier = Modifier
            .size((72 * ringScale).dp)
            .clip(CircleShape)
            .border(3.dp, CueColors.InkPrimary, CircleShape)
            .semantics { contentDescription = "录制快门" }
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(RoundedCornerShape(innerCorner))
                .background(if (isRecording) CueColors.AccentCoral else CueColors.InkPrimary)
        )
    }
}

@Composable
private fun CameraImportButton(onClick: () -> Unit) {
    StudioPill(
        onClick = onClick,
        containerColor = CueColors.SurfaceMuted,
        horizontalPadding = 14.dp,
        verticalPadding = 14.dp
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
private fun CameraGoEditThumb(
    latestThumb: String,
    clipsCount: Int,
    onGoEdit: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable { onGoEdit() }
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
private const val PREF_KEY_FRAMING_COACH = "framing_coach_enabled"

private fun readCurrentDisplayRotation(context: Context): Int {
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

private fun capturePreviewJpegBase64(previewView: PreviewView): String? {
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
private sealed interface AiAdviceUiState {
    data object Preparing : AiAdviceUiState
    data class Ready(val advice: AiCameraAdvice) : AiAdviceUiState
}

/**
 * 配参建议卡（覆盖在取景框上）：逐项 before → after + 数值化依据，一键应用 / 恢复自动 / 取消。
 * 应用前不改动任何参数；点按卡片外遮罩等同取消。
 */
@Composable
private fun AiCameraAdviceOverlay(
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
private fun AiAdviceZonePill(label: String) {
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
private fun AiAdviceRow(item: AiAdviceItem) {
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
private fun ProCinemaTopHudBar(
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
private fun ProMeterLedRow(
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
private fun ProCinemaBottomConsole(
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
                            items(ProCameraController.isoPresets) { iso ->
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
                            items(ProCameraController.shutterPresets) { denom ->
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
                            items(ProCameraController.kelvinPresets) { k ->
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
                            items(ProCameraController.evPresets) { ev ->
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
                            items(focusOptions) { (label, diopter) ->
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
                            items(ProCameraController.fpsPresets) { fps ->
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
                            items(ProCameraController.resolutionPresets) { res ->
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
                            items(CinemaFrameGuide.entries) { guide ->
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
private fun ProParamChip(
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

