package com.cuelens.app.ui.screens

import com.cuelens.app.camera.CaptureQualityAssistant
import com.cuelens.app.camera.CaptureQualityAssistantState
import com.cuelens.app.camera.CaptureQualitySignals
import com.cuelens.app.camera.CaptureSaveFeedbackLogic
import com.cuelens.app.camera.CaptureSaveFeedbackState
import com.cuelens.app.camera.RecordingQualityTracker
import com.cuelens.app.camera.TakeQualitySummary
import com.cuelens.app.camera.TakeReviewAdvisor
import com.cuelens.app.camera.ViewfinderCleanModeLogic
import com.cuelens.app.audioquality.CaptureAudioQualityAction
import com.cuelens.app.audioquality.CaptureAudioQualityCardState
import com.cuelens.app.ui.components.CaptureTakeReviewOverlay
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
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.FlowRow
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
import com.cuelens.app.camera.MotionIntent
import com.cuelens.app.camera.PreRollCheckEngine
import com.cuelens.app.camera.SocialSafeZone
import com.cuelens.app.camera.StableRangeEvidence
import com.cuelens.app.autotag.VoiceAutoTagEngine
import com.cuelens.app.movement.CameraMovementEngine
import com.cuelens.app.movement.CorridorStatus
import com.cuelens.app.movement.MovementCoachState
import com.cuelens.app.movement.MovementSample
import com.cuelens.app.movement.MovementType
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

@kotlin.OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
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
    /** [audioExpected] 为 false 表示本次刻意静音（未开启麦克风 / 定格合成无音轨），R14 停录回顾与 P05 收音检查按静音意图保留。 */
    onClipSaved: (ticket: com.cuelens.app.capture.CaptureTicket?, filePath: String, durationMs: Long, voiceNote: String, bookmarksJson: String, captureMetrics: FrameMetrics?, stableEvidence: StableRangeEvidence?, audioExpected: Boolean) -> Unit,
    /** 任务卡 01：录制开始时立即登记项目 / 分镜 / 本次补拍任务标识，保存时只认票据上的项目。 */
    onBeginCapture: () -> com.cuelens.app.capture.CaptureTicket? = { null },
    onAttachVoiceNote: (clipId: Long, voiceNote: String) -> Unit,
    onImportFromGallery: (List<Uri>) -> Unit,
    onToggleEarphoneHints: (Boolean) -> Unit,
    onToggleLiveDirector: (Boolean) -> Unit = {},
    onAnalyzeLiveFrame: (String) -> Unit = {},
    onGoProjects: () -> Unit,
    onGoEdit: () -> Unit,
    reshootTitle: String? = null,
    reshootDetail: String? = null,
    reshootStableTargetMs: Long? = null,
    isSavingGuidedClip: Boolean = false,
    onOpenStoryboard: () -> Unit = {},
    initialProMode: Boolean = false,
    proModeLaunchNonce: Int = 0,
    voiceCommandEnabled: Boolean = true,
    onToggleVoiceCommand: (Boolean) -> Unit = {},
    onApplyColorLut: (ColorLutPreset) -> Unit = {},
    onRegisterCameraKeyHandler: (((Int) -> Boolean)?) -> Unit = {},
    /** R14：P05 收音检查状态；在随拍页停录后与画面摘要合并成紧凑回顾卡（非随拍页仍由 MainActivity 浮层展示）。 */
    captureAudioQualityCard: CaptureAudioQualityCardState = CaptureAudioQualityCardState.Hidden,
    onCaptureAudioQualityAction: (CaptureAudioQualityAction, Long?) -> Unit = { _, _ -> }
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
    var stoppingRecording by remember { mutableStateOf(false) }
    // 当前这段录制的票据：起录时生成并落盘，Finalize 回调保存时随回调传入，避免读到切项目后的状态或重复起录。
    var captureTicket by remember { mutableStateOf<com.cuelens.app.capture.CaptureTicket?>(null) }
    var recordingStartMs by remember { mutableLongStateOf(0L) }
    var recordingElapsedSec by remember { mutableIntStateOf(0) }
    var recordingQuality by remember { mutableStateOf<RecordingQualityTracker?>(null) }
    var stableTakeMs by remember { mutableLongStateOf(0L) }
    val currentRecordingMetrics by rememberUpdatedState(liveMetrics)
    var expandReshoot by remember(reshootTitle) { mutableStateOf(false) }

    // R14 现场拍摄质量助手：只消费既有分析帧（liveMetrics）与开拍前体检（preRollReport），不新开相机 / 麦克风。
    val qualityAssistant = remember { CaptureQualityAssistant() }
    var qualityAssistantState by remember { mutableStateOf(CaptureQualityAssistantState()) }
    var lastTakeSummary by remember { mutableStateOf<TakeQualitySummary?>(null) }
    var recordingPaused by remember { mutableStateOf(false) }
    // 本次录制是否带声音（false = 刻意静音：未授予麦克风 / 定格合成无音轨），供停录回顾与 P05 按静音意图处理。
    var takeAudioExpected by remember { mutableStateOf(true) }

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
    var showTeleprompter by remember(isTablet) { mutableStateOf(isTablet) }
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
                            // 任务卡 02：语音选镜读取统一计划（与手机 / 平板 / 耳机 / 局域网遥控 / 首页 / 收工检查同源）。
                            val target = VoiceCommandTargetResolver.resolveLockTarget(
                                slots = slots.map { slot ->
                                    val goalState = gapRadar.slotStates.firstOrNull { it.slotId == slot.id }
                                    VoiceSlotOption(
                                        id = slot.id,
                                        title = slot.title,
                                        orderIndex = slot.orderIndex,
                                        isCompleted = goalState?.goalConfirmed ?: slot.isCompleted,
                                        covered = goalState?.covered ?: (slot.id in gapRadar.coveredSlotIds),
                                        confirmed = goalState?.goalConfirmed ?: (slot.id in gapRadar.confirmedSlotIds)
                                    )
                                },
                                lockedSlotId = lockedSlotId,
                                liveDirectorMatchedTitle = liveDirectorHint?.takeIf { !it.isError }?.matchedSlotTitle,
                                gapRadarSuggestedTitle = gapRadar.nextSuggestedSlotTitle,
                                unifiedNextSlotId = gapRadar.nextSuggestedSlotId,
                                unifiedNextIsOptionalRetake = gapRadar.nextShotIsOptionalRetake,
                                unifiedNextBasisLabel = gapRadar.nextShotBasisLabel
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
    // 任务卡 03：取景器纯净模式（可恢复；收起网格 / 构图箭头 / 引导条，录制状态、停止按钮与重要错误始终可见）
    var cleanViewfinder by remember {
        mutableStateOf(
            ViewfinderCleanModeLogic.restorePersisted(
                cameraPrefs.getBoolean(ViewfinderCleanModeLogic.PREF_KEY_CLEAN_VIEWFINDER, false)
            )
        )
    }
    val setCleanViewfinder: (Boolean) -> Unit = { next ->
        cleanViewfinder = next
        cameraPrefs.edit().putBoolean(ViewfinderCleanModeLogic.PREF_KEY_CLEAN_VIEWFINDER, next).apply()
    }
    // 返回键先退出纯净模式（再按一次才离开取景页）
    BackHandler(enabled = cleanViewfinder) {
        setCleanViewfinder(false)
    }
    // 连续保存简短反馈（约 1.8 秒自动消失，后一条替换前一条；不写入常驻场记横幅）
    var saveFeedback by remember { mutableStateOf<CaptureSaveFeedbackState?>(null) }
    var saveFeedbackVisible by remember { mutableStateOf(false) }
    LaunchedEffect(saveFeedback) {
        if (saveFeedback != null && saveFeedbackVisible) {
            delay(CaptureSaveFeedbackLogic.DISPLAY_MS)
            saveFeedbackVisible = false
        }
    }
    // 手机「现场提示」开关（提到顶层：R14 质量助手与手机工具面板共用同一开关，关闭时隐藏建议且不消耗冷却）
    var showQuickCue by remember {
        mutableStateOf(cameraPrefs.getBoolean("camera_phone_show_quick_cue", true))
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
    var showMovementCoach by remember {
        mutableStateOf(cameraPrefs.getBoolean("camera_movement_coach_enabled", false))
    }
    var socialSafeZone by remember {
        val saved = cameraPrefs.getString("camera_social_safe_zone", SocialSafeZone.OFF.name)
        mutableStateOf(SocialSafeZone.entries.firstOrNull { it.name == saved } ?: SocialSafeZone.OFF)
    }
    var showClapperboard by remember { mutableStateOf(false) }
    var clapperTakeNumber by remember { mutableIntStateOf(1) }

    // 情境感知五幕剧情状态机（端侧多传感规则融合，非 AI 模型）
    var showContextDirector by remember {
        mutableStateOf(cameraPrefs.getBoolean("camera_context_director_enabled", true))
    }
    val contextDirectorEngine = remember { com.cuelens.app.contextdirector.ContextDirectorEngine() }
    var contextDirectorState by remember { mutableStateOf<com.cuelens.app.contextdirector.ContextDirectorState?>(null) }

    // 参考大片 / 手绘草图取景教练（纯端侧 CV 统计，非生成式模型）
    var showReferenceCoachDialog by remember { mutableStateOf(false) }
    var referenceBlueprint by remember { mutableStateOf<com.cuelens.app.refcoach.ReferenceShotBlueprint?>(null) }
    var referenceOverlayBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var referenceOverlayOpacity by remember { mutableFloatStateOf(0.55f) }

    // 双机实时「无线导演监视器」机位广播端
    var confirmDirectorHosting by remember { mutableStateOf(false) }
    var directorHosting by remember { mutableStateOf(false) }
    var directorHostInfo by remember { mutableStateOf("") }
    var directorWhisperBanner by remember { mutableStateOf<String?>(null) }
    val directorPreviewJpegRef = remember { java.util.concurrent.atomic.AtomicReference<ByteArray?>(null) }
    val directorServerRef = remember { mutableStateOf<com.cuelens.app.sync.DirectorMonitorServer?>(null) }
    val directorStatusRef = remember {
        java.util.concurrent.atomic.AtomicReference(com.cuelens.app.sync.DirectorCameraStatus())
    }
    val movementEngine = remember { CameraMovementEngine() }
    var movementCoachState by remember { mutableStateOf(MovementCoachState()) }
    // 任务卡 05：运动意图（来自传感器运镜教练的恒速走廊 / 转场镜头推断）随分析帧一起交给稳定区间跟踪器；
    // 刻意运镜（横摇 / 俯仰 / 环绕 / 推拉 / 转场）不会仅因画面移动被降为废片。
    val deliberateMotionIntent = remember(movementCoachState, liveMetrics.inferredShotType) {
        val coach = movementCoachState
        when {
            coach.status == CorridorStatus.SMOOTH_IN_CORRIDOR && coach.detectedType != MovementType.STATIC &&
                coach.currentSpeed >= 0.09f -> when (coach.detectedType) {
                MovementType.PAN -> MotionIntent.PAN
                MovementType.TILT -> MotionIntent.TILT
                MovementType.DOLLY_WALK -> MotionIntent.DOLLY_WALK
                MovementType.ORBIT -> MotionIntent.ORBIT
                MovementType.STATIC -> MotionIntent.STATIC
            }
            liveMetrics.inferredShotType == com.cuelens.app.model.ShotType.TRANSITION -> MotionIntent.PAN
            else -> MotionIntent.NONE
        }
    }
    val latestDeliberateMotion by rememberUpdatedState(deliberateMotionIntent)
    var lastMovementUiPushMs by remember { mutableLongStateOf(0L) }
    var lastMovementHapticMs by remember { mutableLongStateOf(0L) }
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
    // 每 10 秒刷新一次电池与热状态 IPC，避免录中每秒跨进程查询引发微卡顿。
    // 提到顶层后同时供开拍前体检条与 R14 质量助手（硬件提醒：存储 / 温控 / 电量）复用，不新增采集。
    val preRollBucket = recordingElapsedSec / 10
    val preRollBattery = remember(preRollBucket, clips.size) {
        val intent = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        if (level >= 0) (level * 100 / scale) else -1
    }
    val preRollThermal = remember(preRollBucket, clips.size) {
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
                delay(280L)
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
                val smoothed = horizonTiltRef[0] * 0.7f + deg * 0.3f
                horizonTiltRef[0] = smoothed
                // 仅在角度变化 >= 0.35° 或跨过水平阈值时才更新 Compose 状态，避免三脚架静止时 16Hz 全屏重组
                val isLevelNow = abs(smoothed) <= 2.5f
                if (abs(smoothed - horizonAngleDeg) >= 0.35f || isLevelNow != wasLeveled) {
                    horizonAngleDeg = smoothed
                }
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

    // 运镜手感教练 & 恒速走廊：仅在开启时注册陀螺仪 / 线性加速度计（无陀螺仪时优雅回退至加速度计高通估算）
    DisposableEffect(showMovementCoach, displayRotation) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gyro = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val linearAccel = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val accelFallback = if (gyro == null || linearAccel == null) {
            sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        } else {
            null
        }
        val useAccelOnly = gyro == null
        var lastGyro = floatArrayOf(0f, 0f, 0f)
        var lastLinAccelG = 0f
        var gravity = floatArrayOf(0f, 0f, 0f)
        var gravityInit = false

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_GYROSCOPE -> {
                        lastGyro[0] = event.values[0]
                        lastGyro[1] = event.values[1]
                        lastGyro[2] = event.values[2]
                    }
                    Sensor.TYPE_LINEAR_ACCELERATION -> {
                        val ax = event.values[0]
                        val ay = event.values[1]
                        val az = event.values[2]
                        lastLinAccelG = kotlin.math.sqrt(ax * ax + ay * ay + az * az) / 9.81f
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        if (!gravityInit) {
                            gravity[0] = event.values[0]
                            gravity[1] = event.values[1]
                            gravity[2] = event.values[2]
                            gravityInit = true
                        }
                        val alpha = 0.85f
                        gravity[0] = alpha * gravity[0] + (1f - alpha) * event.values[0]
                        gravity[1] = alpha * gravity[1] + (1f - alpha) * event.values[1]
                        gravity[2] = alpha * gravity[2] + (1f - alpha) * event.values[2]
                        val lx = event.values[0] - gravity[0]
                        val ly = event.values[1] - gravity[1]
                        val lz = event.values[2] - gravity[2]
                        lastLinAccelG = kotlin.math.sqrt(lx * lx + ly * ly + lz * lz) / 9.81f
                    }
                }
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastMovementUiPushMs < 95L) return
                lastMovementUiPushMs = nowMs
                val next = movementEngine.pushSample(
                    MovementSample(
                        timeMs = nowMs,
                        yawRate = lastGyro[1],
                        pitchRate = lastGyro[0],
                        rollRate = lastGyro[2],
                        linearAccelG = lastLinAccelG,
                        estimatedFromAccelOnly = useAccelOnly
                    )
                )
                movementCoachState = next
                if (recordingStarted && (next.isJerkySpike || next.status == CorridorStatus.TOO_FAST)) {
                    if (nowMs - lastMovementHapticMs >= 1800L) {
                        lastMovementHapticMs = nowMs
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        if (showMovementCoach && sensorManager != null) {
            movementEngine.reset()
            gyro?.let { sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
            linearAccel?.let { sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
            accelFallback?.let { sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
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
    androidx.activity.compose.BackHandler(enabled = isRecording) {
        if (!stoppingRecording) {
            stoppingRecording = true
            activeRecording?.stop()
        }
    }

    // R14 停录后回顾：只有后台收音结果已返回、且当前未在录制 / 保存时，才把画面摘要与收音结论合并显示。
    val audioQualityResult = captureAudioQualityCard as? CaptureAudioQualityCardState.Result
    val postTakeReview = remember(
        captureAudioQualityCard,
        lastTakeSummary,
        takeAudioExpected,
        isRecording,
        stoppingRecording,
        recordingStarted,
        isSavingGuidedClip
    ) {
        if (audioQualityResult == null || isRecording || stoppingRecording || recordingStarted || isSavingGuidedClip) {
            null
        } else {
            TakeReviewAdvisor.build(
                live = lastTakeSummary,
                audio = audioQualityResult.assessment,
                durationMs = audioQualityResult.request.sourceDurationMs,
                deliberateSilence = !takeAudioExpected
            ).takeIf { it.show }
        }
    }

    // R14 现场拍摄质量助手采样：每 250ms 读取一次既有分析帧（liveMetrics），不额外打开相机 / 麦克风。
    // 分析帧未更新超过 900ms、暂停、退后台、纯净取景、关闭「现场提示」或回顾卡显示时保持未知 / 隐藏，不消耗冷却。
    val latestQualityFrame by rememberUpdatedState(liveMetrics)
    val latestPreRollReport by rememberUpdatedState(preRollReport)
    val latestReviewVisible by rememberUpdatedState(postTakeReview != null)
    val latestTablet by rememberUpdatedState(isTablet)
    LaunchedEffect(qualityAssistant) {
        var lastFrameRef: FrameMetrics? = null
        var lastFreshAtMs = 0L
        var lastFacing = useFrontCamera
        while (isActive) {
            val now = SystemClock.elapsedRealtime()
            val frame = latestQualityFrame
            if (useFrontCamera != lastFacing) {
                // 前后镜头切换：旧镜头的帧不再计入新鲜度，等新镜头分析帧到达后再重新累计。
                lastFacing = useFrontCamera
                lastFrameRef = null
                lastFreshAtMs = 0L
            }
            if (frame !== lastFrameRef && frame.inferenceTimeMs > 0f) {
                lastFrameRef = frame
                lastFreshAtMs = now
            }
            val fresh = frame.inferenceTimeMs > 0f && lastFreshAtMs > 0L &&
                now - lastFreshAtMs <= CaptureQualityAssistant.STALE_AFTER_MS
            val hiddenByUi = cleanViewfinder || (!latestTablet && !showQuickCue) || !lifecycleStarted || latestReviewVisible
            qualityAssistantState = when {
                hiddenByUi -> qualityAssistant.setUiSuppressed(true, now)
                recordingPaused -> qualityAssistant.onRecordingPaused(now)
                fresh -> {
                    qualityAssistant.setUiSuppressed(false, now)
                    qualityAssistant.observe(
                        CaptureQualitySignals.fromFrame(
                            frame = frame,
                            timeMs = now,
                            deliberateMotion = latestDeliberateMotion.deliberate,
                            preRollReport = latestPreRollReport
                        )
                    )
                }
                else -> {
                    qualityAssistant.setUiSuppressed(false, now)
                    qualityAssistant.onSignalLost(now)
                }
            }
            delay(250L)
        }
    }

    // 前后镜头切换：清空旧镜头结论与冷却，保留用户的静音 / 隐藏选择（新镜头需重新连续确认）。
    LaunchedEffect(useFrontCamera) {
        qualityAssistantState = qualityAssistant.onCameraSwitch(SystemClock.elapsedRealtime())
    }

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

    LaunchedEffect(recordingStarted, recordingQuality, reshootStableTargetMs) {
        val quality = recordingQuality ?: return@LaunchedEffect
        if (!recordingStarted) return@LaunchedEffect
        while (true) {
            quality.sample(SystemClock.elapsedRealtime(), currentRecordingMetrics, latestDeliberateMotion)
            val next = quality.longestStableMs
            val target = reshootStableTargetMs
            if (target != null && stableTakeMs < target && next >= target) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            stableTakeMs = next
            delay(250L)
        }
    }

    val onToggleShutter = {
        val vc = videoCapture
        if (vc != null && !isSavingGuidedClip) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            // 直接读取当前状态（而非本次重组捕获的 isRecording 布尔值），连续点按时第二次点按会被忽略。
            if (activeRecording != null) {
                // 停录前先释放口令采集，避免与录像收尾争用麦克风；Finalize 后由仲裁自动恢复待机监听
                if (!stoppingRecording) {
                    stoppingRecording = true
                    voiceCommandListener.suspendCapture()
                    activeRecording?.stop()
                }
            } else if (captureTicket != null || recordingStarted || stoppingRecording) {
                // 起录请求尚未得到 Finalize：忽略重复点按，避免同时开启两段录制产生重复片段。
            } else {
                val ticket = onBeginCapture()
                if (ticket == null) {
                    cameraHudNote = "请先选择项目后再录制"
                } else {
                    captureTicket = ticket
                    val dir = File(context.filesDir, "clips").apply { if (!exists()) mkdirs() }
                    val outFile = File(dir, "clip_${System.currentTimeMillis()}.mp4")
                    val outputOptions = FileOutputOptions.Builder(outFile).build()
                    recordingStartMs = System.currentTimeMillis()
                    // 任务卡 05：用户点按录制时刻（单调时钟），与 CameraX Start 事件一起计算开始延迟并校准采样时间轴。
                    val requestedAtElapsedMs = SystemClock.elapsedRealtime()
                    activeBookmarks.clear()
                    if (showMovementCoach) movementEngine.reset()
                    recordingStarted = false
                    val takeQuality = RecordingQualityTracker()
                    stableTakeMs = 0
                    recordingQuality = takeQuality
                    // R14：新一段开始前重置质量助手本次统计与暂停标记；收起上一段可能残留的停录回顾卡（只改界面状态，不删片）。
                    recordingPaused = false
                    takeAudioExpected = hasAudioPerm
                    lastTakeSummary = null
                    onCaptureAudioQualityAction(CaptureAudioQualityAction.SKIP, null)
                    // 起录前先释放口令采集，保证 CameraX 录像音频链路先拿到麦克风；
                    // 收到 Start 事件后仲裁切到 LISTENING_SHARED，用独立 16kHz 采集与录像同应用共享麦克风
                    voiceCommandListener.suspendCapture()
                    val pending = vc.output
                        .prepareRecording(context, outputOptions)
                        .let { p -> if (hasAudioPerm) p.withAudioEnabled() else p }
                    try {
                        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
                            if (event is VideoRecordEvent.Start) {
                                // 以实际 Start 事件作为采样时间轴起点，并记录点按 → Start 的开始延迟。
                                val startElapsedMs = SystemClock.elapsedRealtime()
                                takeQuality.markStart(startElapsedMs, requestedAtElapsedMs)
                                recordingStarted = true
                                recordingPaused = false
                                qualityAssistantState = qualityAssistant.onTakeStarted(startElapsedMs)
                            }
                            if (event is VideoRecordEvent.Pause) {
                                val pauseElapsedMs = SystemClock.elapsedRealtime()
                                takeQuality.markPause(pauseElapsedMs)
                                recordingPaused = true
                                qualityAssistantState = qualityAssistant.onRecordingPaused(pauseElapsedMs)
                            }
                            if (event is VideoRecordEvent.Resume) {
                                val resumeElapsedMs = SystemClock.elapsedRealtime()
                                takeQuality.markResume(resumeElapsedMs)
                                recordingPaused = false
                                qualityAssistantState = qualityAssistant.onRecordingResumed(resumeElapsedMs)
                            }
                            if (event is VideoRecordEvent.Finalize) {
                                val stopElapsedMs = SystemClock.elapsedRealtime()
                                recordingStarted = false
                                recordingPaused = false
                                // R14：收起本次提示并生成画面质量摘要，供停录回顾与收音结果合并显示。
                                lastTakeSummary = qualityAssistant.onTakeFinished(stopElapsedMs)
                                qualityAssistantState = qualityAssistant.snapshot()
                                val ticketForSave = captureTicket
                                captureTicket = null
                                val duration = (event.recordingStats.recordedDurationNanos / 1_000_000L)
                                    .takeIf { it > 0L } ?: (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(1000L)
                                recordingQuality = null
                                if (!event.hasError()) {
                                    val movementSummary = if (showMovementCoach) movementEngine.buildSummary() else null
                                    val autoTaggedNote = VoiceAutoTagEngine.parse(pendingVoiceNote).formattedNote
                                    val noteSnapshot = CameraMovementEngine.appendSummaryTag(autoTaggedNote, movementSummary)
                                    val bmJson = AudioBeatDetector.encodeLongListJson(activeBookmarks.toList())
                                    // 任务卡 05：录制结束只做一次校准与候选筛选，生成轻量证据（不在帧循环写数据库 / 长期持有整帧）。
                                    val stableEvidence = runCatching {
                                        takeQuality.finalize(stopElapsedMs, duration, System.currentTimeMillis())
                                    }.getOrNull()
                                    onClipSaved(ticketForSave, outFile.absolutePath, duration, noteSnapshot, bmJson, takeQuality.representativeFrame(), stableEvidence, takeAudioExpected)
                                    pendingVoiceNote = ""
                                    activeBookmarks.clear()
                                    // 任务卡 03：保存后只给简短反馈（约 1.8s 自动消失；连续保存合并为「已连续保存 N 段」），
                                    // 不再把保存提示写进常驻的场记横幅；口述场记结果仍由说场记流程写入 voiceStatusHint。
                                    saveFeedback = CaptureSaveFeedbackLogic.afterSave(
                                        previous = saveFeedback,
                                        nowMs = SystemClock.elapsedRealtime(),
                                        durationMs = duration,
                                        totalClips = clips.size + 1
                                    )
                                    saveFeedbackVisible = true
                                } else {
                                    cameraHudNote = "录制失败 (code=${event.error})"
                                }
                                activeRecording = null
                                stoppingRecording = false
                            }
                        }
                    } catch (e: Exception) {
                        captureTicket = null
                        recordingQuality = null
                        recordingPaused = false
                        lastTakeSummary = null
                        cameraHudNote = "无法开始录制，请稍后重试"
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
                // 任务卡 02：耳机「锁下一镜」读取统一计划：已锁定时取下一个未完成目标，无缺口时进入可选补拍；
                // 不再按旧的 isCompleted 字段挑槽位。
                val targetId = gapRadar.nextSuggestedSlotId
                val targetSlot = targetId?.let { id -> slots.firstOrNull { it.id == id } }
                when {
                    targetId == null -> {
                        voiceStatusHint = "当前项目暂无分镜目标"
                        voiceCueManager.speakHintThrottled("当前项目暂无分镜目标", enabled = earbudState.route.isPrivateEarbud)
                    }
                    targetId != lockedSlotId -> {
                        onLockSlot(targetId)
                        voiceStatusHint = if (gapRadar.nextShotIsOptionalRetake) {
                            "已进入可选补拍：${targetSlot?.title.orEmpty()}"
                        } else if (lockedSlotId != null) {
                            "下一镜（锁定之后）：${targetSlot?.title.orEmpty()}"
                        } else {
                            "已锁定下一镜：${targetSlot?.title.orEmpty()}"
                        }
                    }
                    else -> {
                        // 只剩当前锁定目标：保持锁定，不重复切换，明确提示进入可选补拍。
                        voiceStatusHint = "其余目标均已有素材，可选补拍「${targetSlot?.title.orEmpty()}」"
                        voiceCueManager.speakHintThrottled(voiceStatusHint.orEmpty(), enabled = earbudState.route.isPrivateEarbud)
                    }
                }
            }
            EarbudBlindAction.SPEAK_NEXT_GAP -> {
                val msg = if (gapRadar.nextShotIsOptionalRetake) {
                    "可选补拍：${gapRadar.nextSuggestedSlotTitle.ifBlank { gapRadar.radarMessage }}"
                } else {
                    gapRadar.nextSuggestedSlotTitle.ifBlank { gapRadar.radarMessage }
                }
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
            directorServerRef.value?.stop()
            directorServerRef.value = null
            referenceOverlayBitmap?.recycle()
            referenceOverlayBitmap = null
        }
    }

    // 情境感知状态机更新（随实时帧指标与槽位完成进度驱动）
    val currentTemplate = remember(project?.templateName) {
        runCatching { SceneTemplate.valueOf(project?.templateName ?: SceneTemplate.CUSTOM.name) }
            .getOrDefault(SceneTemplate.CUSTOM)
    }
    LaunchedEffect(showContextDirector, liveMetrics, slots, gapRadar.coveredSlotIds, currentTemplate) {
        if (!showContextDirector) {
            contextDirectorState = null
            return@LaunchedEffect
        }
        val coveredSlots = slots.map { slot ->
            slot.copy(isCompleted = slot.id in gapRadar.coveredSlotIds)
        }
        val completedCount = coveredSlots.count { it.isCompleted }
        val motionIntensity = ((100 - liveMetrics.stabilityScore).coerceIn(0, 100) / 100f)
        val snap = com.cuelens.app.contextdirector.ContextSensorSnapshot(
            template = currentTemplate,
            stabilityScore = liveMetrics.stabilityScore,
            exposureScore = liveMetrics.exposureScore,
            colorCastBias = liveMetrics.colorCastBias,
            lumaMean = if (liveMetrics.meanLuma >= 0) liveMetrics.meanLuma.toFloat() else 128f,
            motionIntensity = motionIntensity,
            audioEnergyRms = 0f, // 取景分析未采集声压，不把口述开关当成音频信号。
            completedSlotCount = completedCount,
            totalSlotCount = slots.size,
            currentShotType = liveMetrics.inferredShotType,
            timestampMs = System.currentTimeMillis()
        )
        contextDirectorState = contextDirectorEngine.evaluate(snap, coveredSlots)
    }

    // 无线导演监看：同步最新机位遥测快照
    val latestDirectorCommandExecutor = rememberUpdatedState<(com.cuelens.app.sync.DirectorCommand) -> com.cuelens.app.sync.DirectorCommandAck> { cmd ->
        val mainExecutor = ContextCompat.getMainExecutor(context)
        when (cmd.type) {
            com.cuelens.app.sync.DirectorCommandType.TOGGLE_RECORD -> {
                mainExecutor.execute { if (directorHosting && lifecycleStarted) onToggleShutter() }
                com.cuelens.app.sync.DirectorCommandAck(true, "已切换录制状态")
            }
            com.cuelens.app.sync.DirectorCommandType.MARK_HIGHLIGHT -> {
                mainExecutor.execute {
                    if (!directorHosting || !lifecycleStarted) return@execute
                    if (activeRecording != null) {
                        val tMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(200L)
                        activeBookmarks.add(tMs)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        directorWhisperBanner = "导演已同步打下高光点 (${tMs / 1000f}s)"
                    } else {
                        directorWhisperBanner = "导演请求打高光（当前未在录制）"
                    }
                }
                com.cuelens.app.sync.DirectorCommandAck(true, "已收到高光指令")
            }
            com.cuelens.app.sync.DirectorCommandType.NEXT_SLOT -> {
                // 任务卡 02：局域网遥控「下一槽位」读取统一计划（与手机 / 平板 / 耳机 / 语音 / 首页 / 收工检查同源）。
                mainExecutor.execute {
                    if (!directorHosting || !lifecycleStarted) return@execute
                    val targetId = gapRadar.nextSuggestedSlotId
                    val targetSlot = targetId?.let { id -> slots.firstOrNull { it.id == id } }
                    when {
                        targetId == null -> directorWhisperBanner = "导演下一镜：当前项目暂无分镜目标"
                        targetId != lockedSlotId -> {
                            onLockSlot(targetId)
                            directorWhisperBanner = when {
                                gapRadar.nextShotIsOptionalRetake ->
                                    "导演进入可选补拍：${targetSlot?.title ?: "自由拍摄"}"
                                lockedSlotId != null ->
                                    "导演下一镜（锁定之后）：${targetSlot?.title ?: "自由拍摄"}"
                                else -> "导演切换槽位：${targetSlot?.title ?: "自由拍摄"}"
                            }
                        }
                        else -> directorWhisperBanner =
                            "导演下一镜：其余目标均已有素材，可选补拍「${targetSlot?.title ?: "自由拍摄"}」"
                    }
                }
                com.cuelens.app.sync.DirectorCommandAck(true, "已按统一计划切换下一镜")
            }
            com.cuelens.app.sync.DirectorCommandType.WHISPER_CUE -> {
                val msg = cmd.payload.trim().take(48)
                mainExecutor.execute {
                    if (!directorHosting || !lifecycleStarted) return@execute
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    directorWhisperBanner = if (msg.isNotBlank()) "导演提示：$msg" else null
                    if (msg.isNotBlank() && earbudState.route.isPrivateEarbud) {
                        voiceCueManager.speakHintThrottled(msg, enabled = true)
                    }
                }
                com.cuelens.app.sync.DirectorCommandAck(true, "已送达拍摄者")
            }
        }
    }
    LaunchedEffect(
        project?.title, activeRecording, recordingElapsedSec, lockedSlotId,
        slots, liveMetrics, contextDirectorState, activeBookmarks.size
    ) {
        val activeSlotTitle = slots.firstOrNull { it.id == lockedSlotId }?.title.orEmpty()
        directorStatusRef.set(
            com.cuelens.app.sync.DirectorCameraStatus(
                deviceName = Build.MODEL.orEmpty().ifBlank { "CueLens机位" },
                projectTitle = project?.title.orEmpty(),
                isRecording = activeRecording != null,
                recordingElapsedSec = recordingElapsedSec,
                activeSlotTitle = activeSlotTitle,
                sharpnessScore = liveMetrics.sharpnessScore,
                exposureScore = liveMetrics.exposureScore,
                stabilityScore = liveMetrics.stabilityScore,
                shotType = liveMetrics.inferredShotType.label,
                contextPhaseLabel = contextDirectorState?.phaseDisplayLabel.orEmpty(),
                serverTimeMs = System.currentTimeMillis(),
                highlightCount = activeBookmarks.size
            )
        )
    }
    if (confirmDirectorHosting) {
        CueAlertDialog(
            onDismissRequest = { confirmDirectorHosting = false },
            title = { CueDialogTitle(title = "开启无线导演监看？") },
            text = {
                Text("同一局域网可发现设备名。配对后，对方能看到低清取景画面、项目名和拍摄状态，并能遥控录制。连接使用明文 HTTP，请仅在可信网络中开启，并只向队友提供 PIN。退到后台自动关闭。")
            },
            confirmButton = {
                CuePrimaryButton("开启监看", onClick = {
                    confirmDirectorHosting = false
                    directorHosting = true
                })
            },
            dismissButton = { CueTextAction("取消", onClick = { confirmDirectorHosting = false }) }
        )
    }
    LaunchedEffect(directorHosting, lifecycleStarted) {
        if (!directorHosting || !lifecycleStarted) {
            directorHosting = false
            directorServerRef.value?.stop()
            directorServerRef.value = null
            directorPreviewJpegRef.set(null)
            directorHostInfo = ""
            return@LaunchedEffect
        }
        val server = try {
            com.cuelens.app.sync.DirectorMonitorServer(
                deviceName = Build.MODEL.orEmpty().ifBlank { "CueLens机位" },
                statusProvider = { directorStatusRef.get() },
                previewJpegProvider = { directorPreviewJpegRef.get() },
                onCommandReceived = { cmd -> latestDirectorCommandExecutor.value(cmd) }
            )
        } catch (e: java.io.IOException) {
            directorHosting = false
            directorWhisperBanner = "监看启动失败，请检查局域网连接后重试"
            return@LaunchedEffect
        }
        directorServerRef.value = server
        val ip = com.cuelens.app.sync.LanRelayTransport.findLocalIpv4Address()
        directorHostInfo = "$ip:${server.port} · PIN ${server.pairingPin}"
        // 仅在广播开启期间每 280ms 抓一帧低分 JPEG（320×180 Q60），常态零开销
        while (isActive && directorHosting) {
            val bmp = runCatching { previewView.bitmap }.getOrNull()
            if (bmp != null) {
                val jpeg = withContext(Dispatchers.Default) {
                    runCatching {
                        val scaled = Bitmap.createScaledBitmap(bmp, 320, 180, true)
                        val baos = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 60, baos)
                        scaled.recycle()
                        baos.toByteArray()
                    }.getOrNull()
                }
                bmp.recycle()
                if (jpeg != null) directorPreviewJpegRef.set(jpeg)
            }
            delay(280L)
        }
    }
    LaunchedEffect(directorWhisperBanner) {
        if (directorWhisperBanner != null) {
            delay(4_500L)
            directorWhisperBanner = null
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

            // 幽灵叠影接镜叠加层（尾帧 Sobel 线稿 / 半透重影）；纯净模式下收起
            val matchCutOverlayAllowed = ViewfinderCleanModeLogic.overlayVisible(cleanViewfinder, true)
            if (matchCutState.enabled && matchCutOverlayBitmap != null && matchCutOverlayAllowed) {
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

            // 社媒 9:16 竖屏 UI 遮挡安全区虚线框；纯净模式下收起
            if (ViewfinderCleanModeLogic.overlayVisible(cleanViewfinder, socialSafeZone != SocialSafeZone.OFF)) {
                SocialSafeZoneOverlay(
                    zone = socialSafeZone,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 参考大片 / 手绘草图线稿叠加层与实时贴合度 HUD
            val activeRefBp = referenceBlueprint
            val activeRefBmp = referenceOverlayBitmap
            val refAlignment = remember(activeRefBp, liveMetrics) {
                activeRefBp?.let { com.cuelens.app.refcoach.ReferenceShotAnalyzer.evaluateLiveAlignment(it, liveMetrics) }
            }
            val referenceOverlayAllowed = ViewfinderCleanModeLogic.overlayVisible(cleanViewfinder, true)
            if (activeRefBp != null && activeRefBmp != null && refAlignment != null && referenceOverlayAllowed) {
                com.cuelens.app.ui.components.ReferenceCoachViewfinderOverlay(
                    blueprint = activeRefBp,
                    overlayBitmap = activeRefBmp,
                    alignment = refAlignment,
                    opacity = referenceOverlayOpacity,
                    onOpacityChange = { referenceOverlayOpacity = it },
                    onClose = {
                        referenceBlueprint = null
                        referenceOverlayBitmap?.recycle()
                        referenceOverlayBitmap = null
                    },
                    modifier = Modifier.fillMaxSize(),
                    showControls = isTablet
                )
            }

            // 三分法九宫格 + 动态水平仪 + 对焦环 + 构图箭头/取景教练引导；纯净模式下只保留对焦环，收起网格与构图箭头
            CameraGridAndGuidesCanvas(
                proSettings = proSettings,
                showGridAndLevel = ViewfinderCleanModeLogic.gridVisible(cleanViewfinder, showGridAndLevel),
                horizonAngleDeg = horizonAngleDeg,
                showFramingCoach = ViewfinderCleanModeLogic.framingCoachVisible(cleanViewfinder, showFramingCoach),
                framingCoachState = framingCoachState,
                focusRingPoint = focusRingPoint
            )

            var coachOverlayHeightPx by remember { mutableIntStateOf(0) }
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
                // 定格 / 延时合成同样在开始编码前取票据，保证项目归属取自用户点击「合成」时的项目。
                val timelapseTicket = onBeginCapture()
                val encoded = TimelapseEncoder.encodeFramesToMp4(
                    frameFiles = timelapseFrames.toList(),
                    outFile = outFile,
                    fps = timelapseState.mode.targetFps
                )
                if (encoded != null) {
                    val (mp4, durMs) = encoded
                    // 定格 / 延时合成无音轨：按刻意静音处理，不把「无音轨」当作收音问题提示；清空上一段实拍摘要避免串用。
                    lastTakeSummary = null
                    takeAudioExpected = false
                    onClipSaved(timelapseTicket, mp4.absolutePath, durMs, "${timelapseState.mode.label}合成（${timelapseFrames.size}帧）", "[]", null, null, false)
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

            if (showReferenceCoachDialog) {
                com.cuelens.app.ui.components.ReferenceCoachDialog(
                    currentBlueprint = referenceBlueprint,
                    onApplyBlueprint = { bp, bmp ->
                        val old = referenceOverlayBitmap
                        referenceBlueprint = bp
                        referenceOverlayBitmap = bmp
                        if (old !== bmp) old?.recycle()
                    },
                    onApplyLut = { lut -> onApplyColorLut(lut) },
                    onClearBlueprint = {
                        referenceBlueprint = null
                        referenceOverlayBitmap?.recycle()
                        referenceOverlayBitmap = null
                    },
                    onDismiss = { showReferenceCoachDialog = false }
                )
            }
            if (showClapperboard) {
                val activeSlot = slots.firstOrNull { it.id == lockedSlotId }
                    ?: slots.firstOrNull { it.id == gapRadar.nextSuggestedSlotId }
                    ?: slots.firstOrNull()
                val sceneIdx = if (activeSlot != null) (activeSlot.orderIndex + 1) else 1
                DigitalClapperboardDialog(
                    projectTitle = project?.title.orEmpty(),
                    sceneTitle = activeSlot?.title.orEmpty(),
                    sceneIndex = sceneIdx,
                    initialTake = clapperTakeNumber,
                    onClapMarked = { noteTag, nextTake ->
                        clapperTakeNumber = nextTake
                        pendingVoiceNote = if (pendingVoiceNote.isBlank()) {
                            noteTag
                        } else {
                            "${pendingVoiceNote.replace(Regex("\\[场记板·[^\\]]+\\]"), "").trim()} $noteTag"
                        }
                        voiceStatusHint = "已打板标记 $noteTag"
                    },
                    onDismiss = { showClapperboard = false }
                )
            }
            val proConsole: @Composable () -> Unit = {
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
            }

            val detailedControls: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // R14 质量助手（平板）：放在工具列最上方，不遮挡录制键 / 计时 / 镜头中心；手机在顶部栏下方单独显示。
                    if (isTablet) {
                        qualityAssistantState.tip?.let { tip ->
                            CaptureQualityTipPill(
                                tip = tip,
                                onMuteForTake = {
                                    qualityAssistantState = qualityAssistant.muteForTake(SystemClock.elapsedRealtime())
                                },
                                onHide = {
                                    qualityAssistantState = qualityAssistant.hideCurrentTip(SystemClock.elapsedRealtime())
                                },
                                modifier = Modifier.align(Alignment.CenterHorizontally)
                            )
                        }
                    }
                    if (!isTablet) {
                        CameraPhoneAdvancedSwitches(
                            liveDirector = vlmConfig.aiLiveDirectorEnabled,
                            earphoneHints = vlmConfig.earphoneHintsEnabled,
                            matchCut = matchCutState.enabled,
                            onToggleLiveDirector = { onToggleLiveDirector(!vlmConfig.aiLiveDirectorEnabled) },
                            onToggleEarphoneHints = { onToggleEarphoneHints(!vlmConfig.earphoneHintsEnabled) },
                            onToggleMatchCut = { matchCutState = matchCutState.copy(enabled = !matchCutState.enabled) }
                        )
                    }
                    // 贴镜位置：放在最靠近前置镜头的顶部边缘，减少口播眼神偏移
                    AnimatedVisibility(visible = showTeleprompter && (!isTablet || teleprompterState.placement == TeleprompterPlacement.EYE_LINE_TOP)) {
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

                    if (isTablet) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StudioPill(
                                onClick = onGoProjects,
                                enabled = !isRecording,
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

                            CameraGapRadarCard(
                                lockedSlot = lockedSlot,
                                liveDirectorHint = liveDirectorHint,
                                gapRadar = gapRadar,
                                slotsExpanded = slotsExpanded,
                                isAnalyzingLiveScene = isAnalyzingLiveScene,
                                feedbackMessage = feedbackMessage,
                                onToggleSlotsExpanded = { slotsExpanded = !slotsExpanded },
                                onTriggerLiveAiCheck = { triggerLiveAiCheck(true) },
                                onCalibrateGapHint = onCalibrateGapHint,
                                onDismissFeedback = onDismissFeedback,
                                modifier = Modifier.weight(1f)
                            )

                            // 3×2 对称开关组：AI 看图 / 耳机提示 / 提词器；网格与水平仪 / 取景教练 / 幽灵叠影 + 简洁/展开切换
                            CameraQuickToolGrid(
                                hudCompactMode = hudCompactMode,
                                liveDirectorActive = vlmConfig.aiLiveDirectorEnabled && vlmConfig.hasValidKey,
                                earphoneHintsEnabled = vlmConfig.earphoneHintsEnabled,
                                showTeleprompter = showTeleprompter,
                                showGridAndLevel = showGridAndLevel,
                                showFramingCoach = showFramingCoach,
                                matchCutEnabled = matchCutState.enabled,
                                onToggleCompactMode = {
                                    val next = !hudCompactMode
                                    hudCompactMode = next
                                    cameraPrefs.edit().putBoolean("camera_hud_compact_mode", next).apply()
                                },
                                onToggleLiveDirector = { onToggleLiveDirector(!vlmConfig.aiLiveDirectorEnabled) },
                                onToggleEarphoneHints = { onToggleEarphoneHints(!vlmConfig.earphoneHintsEnabled) },
                                onToggleTeleprompter = { showTeleprompter = !showTeleprompter },
                                onToggleGridAndLevel = { showGridAndLevel = !showGridAndLevel },
                                onToggleFramingCoach = { toggleFramingCoach() },
                                onToggleMatchCut = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    matchCutState = matchCutState.copy(enabled = !matchCutState.enabled)
                                },
                                cleanViewfinder = cleanViewfinder,
                                onToggleCleanViewfinder = { setCleanViewfinder(!cleanViewfinder) }
                            )
                        }

                    }

                    AnimatedVisibility(visible = slotsExpanded) {
                        CameraSlotsChipRow(
                            slots = slots,
                            lockedSlotId = lockedSlotId,
                            liveDirectorMatchedTitle = liveDirectorHint?.matchedSlotTitle,
                            slotStates = gapRadar.slotStates,
                            nextSuggestedSlotId = gapRadar.nextSuggestedSlotId,
                            nextShotIsOptionalRetake = gapRadar.nextShotIsOptionalRetake,
                            onOpenStoryboard = onOpenStoryboard,
                            onLockSlot = { slotId ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLockSlot(slotId)
                            }
                        )
                    }

                    // 端侧遥测微胶囊 + REC 计时
                    CameraTelemetryAndRecRow(
                        liveMetrics = liveMetrics,
                        cameraHudNote = cameraHudNote,
                        telemetryExpanded = telemetryExpanded,
                        onToggleTelemetry = { telemetryExpanded = !telemetryExpanded },
                        isRecordingActive = activeRecording != null,
                        bookmarksCount = activeBookmarks.size,
                        recordingElapsedSec = recordingElapsedSec,
                        onMarkBookmark = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val tMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(200L)
                            activeBookmarks.add(tMs)
                        }
                    )

                    // 语音口令状态行：简洁视野下折叠收起，减少小屏取景遮挡
                    AnimatedVisibility(visible = !isTablet || !hudCompactMode) {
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
                                    message = if (gapRadar.nextShotIsOptionalRetake) {
                                        "耳机耳语通道正常，可选补拍：${gapRadar.nextSuggestedSlotTitle}"
                                    } else {
                                        "耳机耳语通道正常，下一镜：${gapRadar.nextSuggestedSlotTitle}"
                                    },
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
                    AnimatedVisibility(visible = isTablet && showTeleprompter && teleprompterState.placement == TeleprompterPlacement.FLOATING_COMPACT) {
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
                    AnimatedVisibility(visible = !isTablet || !hudCompactMode) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                                    PreRollCheckStrip(report = preRollReport, modifier = Modifier.horizontalScroll(rememberScrollState()))
                                    if (falseColorEnabled) {
                                        FalseColorLegendBar()
                                    } else {
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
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
                                            StudioPill(
                                                onClick = {
                                                    val next = !showMovementCoach
                                                    showMovementCoach = next
                                                    cameraPrefs.edit().putBoolean("camera_movement_coach_enabled", next).apply()
                                                },
                                                containerColor = if (showMovementCoach) Color(0xFF059669) else Color(0xB80F172A),
                                                horizontalPadding = 8.dp,
                                                verticalPadding = 3.dp,
                                                cornerRadius = 8.dp
                                            ) {
                                                Text(
                                                    text = if (showMovementCoach) "运镜教练开" else "运镜教练",
                                                    fontSize = 9.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            StudioPill(
                                                onClick = {
                                                    val next = socialSafeZone.next()
                                                    socialSafeZone = next
                                                    cameraPrefs.edit().putString("camera_social_safe_zone", next.name).apply()
                                                },
                                                containerColor = if (socialSafeZone != SocialSafeZone.OFF) Color(0xFF2563EB) else Color(0xB80F172A),
                                                horizontalPadding = 8.dp,
                                                verticalPadding = 3.dp,
                                                cornerRadius = 8.dp
                                            ) {
                                                Text(
                                                    text = socialSafeZone.shortLabel,
                                                    fontSize = 9.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            StudioPill(
                                                onClick = { showClapperboard = true },
                                                containerColor = Color(0xB80F172A),
                                                horizontalPadding = 8.dp,
                                                verticalPadding = 3.dp,
                                                cornerRadius = 8.dp
                                            ) {
                                                Text(
                                                    text = "场记板",
                                                    fontSize = 9.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            StudioPill(
                                                onClick = {
                                                    val next = !showContextDirector
                                                    showContextDirector = next
                                                    cameraPrefs.edit().putBoolean("camera_context_director_enabled", next).apply()
                                                },
                                                containerColor = if (showContextDirector) Color(0xFF0284C7) else Color(0xB80F172A),
                                                horizontalPadding = 8.dp,
                                                verticalPadding = 3.dp,
                                                cornerRadius = 8.dp
                                            ) {
                                                Text(
                                                    text = if (showContextDirector) "情境开" else "情境",
                                                    fontSize = 9.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            StudioPill(
                                                onClick = { showReferenceCoachDialog = true },
                                                containerColor = if (referenceBlueprint != null) Color(0xFF7C3AED) else Color(0xB80F172A),
                                                horizontalPadding = 8.dp,
                                                verticalPadding = 3.dp,
                                                cornerRadius = 8.dp
                                            ) {
                                                Text(
                                                    text = if (referenceBlueprint != null) "参考开" else "参考",
                                                    fontSize = 9.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            StudioPill(
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    if (directorHosting) directorHosting = false else confirmDirectorHosting = true
                                                },
                                                containerColor = if (directorHosting) Color(0xFFDC2626) else Color(0xB80F172A),
                                                horizontalPadding = 8.dp,
                                                verticalPadding = 3.dp,
                                                cornerRadius = 8.dp
                                            ) {
                                                Text(
                                                    text = if (directorHosting) "监看中" else "监看",
                                                    fontSize = 9.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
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
                            val lightHour = remember(recordingElapsedSec / 60) {
                                java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                            }
                            val lightRadar = remember(lightHour, liveMetrics.lumaHistogram) {
                                LightRadarEngine.evaluate(lightHour, liveMetrics)
                            }
                            // 平板工具列同时可见：质量助手有建议时让位，避免与光影建议重复提示（一次只显示最重要一条）。
                            if (!(isTablet && qualityAssistantState.tip != null)) {
                                LightRadarStrip(report = lightRadar)
                            }
                            if (directorHosting && directorHostInfo.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xD97F1D1D))
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = "无线导演监看广播中 · $directorHostInfo（在平板/队友手机「接力→导演监看」输入）",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                }
                            }
                            directorWhisperBanner?.let { banner ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xE60284C7))
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = banner,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                            val ctxState = contextDirectorState
                            if (showContextDirector && ctxState != null && !proSettings.enabled) {
                                com.cuelens.app.ui.components.ContextDirectorStrip(
                                    state = ctxState,
                                    onActionClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        when (ctxState.actionType) {
                                            com.cuelens.app.contextdirector.ContextActionType.MARK_HIGHLIGHT -> {
                                                if (activeRecording != null) {
                                                    val tMs = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(200L)
                                                    activeBookmarks.add(tMs)
                                                    voiceStatusHint = "情境推荐：已打高光点 (${tMs / 1000f}s)"
                                                } else {
                                                    voiceStatusHint = "开录后可打高光点"
                                                }
                                            }
                                            com.cuelens.app.contextdirector.ContextActionType.SWITCH_SLOT,
                                            com.cuelens.app.contextdirector.ContextActionType.SHOOT_DETAIL -> {
                                                ctxState.recommendedSlotId?.let { onLockSlot(it) }
                                            }
                                            com.cuelens.app.contextdirector.ContextActionType.LOCK_WB_WARM -> {
                                                proSettings = proSettings.copy(enabled = true)
                                                voiceStatusHint = "已开启专业面板，可微调暖白平衡"
                                            }
                                            com.cuelens.app.contextdirector.ContextActionType.SHOOT_ESTABLISHING -> {
                                                voiceStatusHint = "请放慢脚步拍 3–5 秒环境空镜"
                                            }
                                            com.cuelens.app.contextdirector.ContextActionType.NONE -> Unit
                                        }
                                    },
                                    onDismiss = {
                                        showContextDirector = false
                                        cameraPrefs.edit().putBoolean("camera_context_director_enabled", false).apply()
                                    }
                                )
                            }
                            AnimatedVisibility(visible = showMovementCoach) {
                                CameraMovementCoachHud(state = movementCoachState)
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
                        CameraAiAdviceBannerCard(
                            bannerText = aiAdviceBanner.orEmpty(),
                            canUndo = settingsBeforeAdvice != null,
                            onUndo = { undoAiAdvice() },
                            onDismiss = { aiAdviceBanner = null }
                        )
                    }
                    if (!isTablet && proSettings.enabled) proConsole()
                }
            }

            if (isTablet) {
                if (cleanViewfinder) {
                    // 纯净取景（平板 / 横屏大屏）：收起工具面板，只保留退出按钮、录制状态与重要错误
                    CameraCleanModeBar(
                        elapsedSeconds = if (isRecording) recordingElapsedSec else null,
                        onExit = { setCleanViewfinder(false) },
                        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
                    )
                    ViewfinderCleanModeLogic.cleanModeCaption(
                        note = directorWhisperBanner ?: cameraHudNote,
                        isSavingGuidedClip = isSavingGuidedClip,
                        isRecording = isRecording,
                        stableTargetMs = reshootStableTargetMs,
                        stableTakeMs = stableTakeMs
                    )?.let { text ->
                        CameraPhoneCaption(
                            text = text,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 64.dp, start = 12.dp, end = 12.dp),
                            expanded = (directorWhisperBanner ?: cameraHudNote) != null
                        )
                    }
                } else {
                    val reservedPx = if (showFramingCoach && framingCoachState?.primary != null) {
                        maxOf(coachOverlayHeightPx, bottomDockHeightPx)
                    } else bottomDockHeightPx
                    val reservedHeight = with(LocalDensity.current) { reservedPx.toDp() }
                    Box(
                        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
                            .statusBarsPadding().padding(horizontal = 10.dp, vertical = 10.dp)
                            .padding(bottom = reservedHeight).verticalScroll(rememberScrollState())
                    ) { detailedControls() }
                }
                // 连续保存简短反馈（平板 / 横屏同样可见，约 1.8 秒后自动消失）
                if (saveFeedbackVisible) {
                    saveFeedback?.let { fb ->
                        CameraSaveFeedbackPill(
                            state = fb,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = if (cleanViewfinder) 60.dp else 92.dp)
                        )
                    }
                }
            } else {
                var showPhoneTools by remember { mutableStateOf(false) }
                var pendingShotSuggestion by remember(project.id) { mutableStateOf<CameraShotSuggestion?>(null) }
                var showMonitorPairing by remember { mutableStateOf(false) }
                val lockedSlot = slots.firstOrNull { it.id == lockedSlotId }
                val director = contextDirectorState.takeIf { showContextDirector }
                // 任务卡 02：手机「下一镜」直接读取统一计划——已锁定时取下一个未完成目标，无缺口时是可选补拍。
                val nextSlot = slots.firstOrNull { it.id == gapRadar.nextSuggestedSlotId }
                val isOptionalRetake = gapRadar.nextShotIsOptionalRetake && nextSlot != null
                val shotSuggestion = CameraShotSuggestion(
                    radar = gapRadar,
                    director = director.takeIf {
                        nextSlot == null || it?.recommendedSlotId == nextSlot.id || isOptionalRetake
                    },
                    slot = nextSlot,
                    isRetake = isOptionalRetake,
                    framingHint = framingCoachState?.primary?.headline.takeIf { showFramingCoach }
                )
                var showCloudCue by remember { mutableStateOf(false) }
                LaunchedEffect(liveDirectorHint?.updatedAtMs, showCloudCue) {
                    if (showCloudCue) {
                        delay(6_000L)
                        showCloudCue = false
                    }
                }
                val cloudTip = if (showCloudCue && !isRecording) {
                    if (isAnalyzingLiveScene) "正在分析画面…" else liveDirectorHint?.liveTip
                } else null
                val note = directorWhisperBanner ?: cameraHudNote ?: cloudTip
                val cue = if (cleanViewfinder) {
                    // 纯净取景：只保留重要错误 / 正在保存补拍 / 已拍到目标稳定秒数，普通引导与建议全部收起
                    ViewfinderCleanModeLogic.cleanModeCaption(
                        note = note,
                        isSavingGuidedClip = isSavingGuidedClip,
                        isRecording = isRecording,
                        stableTargetMs = reshootStableTargetMs,
                        stableTakeMs = stableTakeMs
                    )
                } else when {
                    isSavingGuidedClip -> "正在保存补拍…"
                    note != null -> note
                    isRecording && reshootStableTargetMs != null ->
                        if (stableTakeMs >= reshootStableTargetMs) "已拍到 ${reshootStableTargetMs / 1000} 秒稳定画面"
                        else "稳定画面 ${stableTakeMs / 1000} / ${reshootStableTargetMs / 1000} 秒"
                    reshootTitle != null && !isRecording -> if (expandReshoot && !reshootDetail.isNullOrBlank()) {
                        reshootDetail
                    } else {
                        "补拍 · $reshootTitle"
                    }
                    isRecording -> null
                    !showQuickCue -> null
                    // R14：质量助手有建议时让出字幕位，避免与取景教练 / 构图提示同时出现（一次只显示最重要一条）。
                    qualityAssistantState.tip != null -> null
                    refAlignment != null -> "参考构图 · " + refAlignment.guidanceText
                    showFramingCoach && framingCoachState?.primary?.tone == com.cuelens.app.model.CoachTone.WARN ->
                        framingCoachState?.primary?.headline
                    lockedSlot != null -> "当前镜头 · " + lockedSlot.title
                    nextSlot != null && isOptionalRetake -> "可选补拍 · " + nextSlot.title
                    nextSlot != null -> "下一镜 · " + nextSlot.title
                    showFramingCoach -> framingCoachState?.primary?.headline
                    else -> null
                }
                Column(Modifier.align(Alignment.TopCenter), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (cleanViewfinder) {
                        // 纯净取景：顶部只保留「退出纯净模式」与录制状态（红点 + 计时），随时可一键恢复
                        CameraCleanModeBar(
                            elapsedSeconds = recordingElapsedSec.takeIf { isRecording },
                            onExit = { setCleanViewfinder(false) },
                            modifier = Modifier.statusBarsPadding()
                        )
                    } else {
                        CameraPhoneTopBar(
                            title = if (proSettings.enabled) "电影专业" else "随拍",
                            elapsedSeconds = recordingElapsedSec.takeIf { isRecording },
                            highlights = activeBookmarks.size,
                            monitoring = directorHosting,
                            onBack = onGoProjects,
                            onTools = { showPhoneTools = true },
                            onMarkHighlight = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val timestamp = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(200L)
                                activeBookmarks.add(timestamp)
                                voiceStatusHint = "已标记高光"
                            }
                        )
                    }
                    if (showTeleprompter && !cleanViewfinder) {
                        teleprompterState.activeLine?.text?.takeIf { it.isNotBlank() }?.let { line ->
                            CameraPhoneCaption(line, Modifier.padding(horizontal = 12.dp), expanded = true)
                        }
                    }
                    // 连续保存简短反馈：后一条直接替换前一条，约 1.8 秒后自动消失
                    if (saveFeedbackVisible) {
                        saveFeedback?.let { fb ->
                            CameraSaveFeedbackPill(
                                state = fb,
                                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 2.dp)
                            )
                        }
                    }
                    // R14 质量助手（手机）：顶部栏下方、镜头中心之上；不遮挡录制计时、底部录制键与镜头中心目标。
                    // 纯净取景 / 关闭「现场提示」时由采样协程隐藏（不消耗冷却）。
                    if (!cleanViewfinder) {
                        qualityAssistantState.tip?.let { tip ->
                            CaptureQualityTipPill(
                                tip = tip,
                                onMuteForTake = {
                                    qualityAssistantState = qualityAssistant.muteForTake(SystemClock.elapsedRealtime())
                                },
                                onHide = {
                                    qualityAssistantState = qualityAssistant.hideCurrentTip(SystemClock.elapsedRealtime())
                                },
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .padding(start = 12.dp, end = 12.dp, top = 2.dp)
                            )
                        }
                    }
                }
                // 停录回顾卡显示时让出底部字幕位，避免两块浮层重叠（回顾卡见下方取景器底部）。
                if (postTakeReview == null) cue?.let { text ->
                    val bottomInset = with(LocalDensity.current) { bottomDockHeightPx.toDp() }
                    CameraPhoneCaption(
                        text = text,
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .padding(start = 12.dp, end = 12.dp, bottom = bottomInset + 8.dp),
                        expanded = note != null || expandReshoot,
                        onClick = if (note == null && !isRecording && !isSavingGuidedClip) ({
                            when {
                                reshootTitle != null -> expandReshoot = !expandReshoot
                                refAlignment != null -> showPhoneTools = true
                                else -> pendingShotSuggestion = shotSuggestion
                            }
                        }) else null
                    )
                }

                if (showPhoneTools && !isRecording) {
                    CameraPhoneToolSheet(
                        onDismiss = { showPhoneTools = false },
                        reference = if (refAlignment != null) ({
                            CameraPhoneReferenceControls(
                                score = refAlignment.matchScore,
                                opacity = referenceOverlayOpacity,
                                onOpacityChange = { referenceOverlayOpacity = it },
                                onClear = {
                                    referenceBlueprint = null
                                    referenceOverlayBitmap?.recycle()
                                    referenceOverlayBitmap = null
                                }
                            )
                        }) else null,
                        actions = listOf(
                            CameraToolAction("下一镜", "查看建议和依据") {
                                showPhoneTools = false
                                pendingShotSuggestion = shotSuggestion
                            },
                            CameraToolAction("现场提示", if (showQuickCue) "取景时显示" else "已隐藏") {
                                showQuickCue = !showQuickCue
                                cameraPrefs.edit().putBoolean("camera_phone_show_quick_cue", showQuickCue).apply()
                            },
                            CameraToolAction("提词器", if (showTeleprompter) "已开启" else "已关闭") {
                                showTeleprompter = !showTeleprompter
                                if (showTeleprompter) showPhoneTools = false
                            },
                            CameraToolAction("网格与水平仪", if (showGridAndLevel) "已开启" else "已关闭") {
                                showGridAndLevel = !showGridAndLevel
                            },
                            CameraToolAction(
                                ViewfinderCleanModeLogic.ENTER_LABEL,
                                ViewfinderCleanModeLogic.toolsToggleState(cleanViewfinder)
                            ) {
                                showPhoneTools = false
                                setCleanViewfinder(!cleanViewfinder)
                            },
                            CameraToolAction("参考构图", if (referenceBlueprint != null) "已添加参考" else "导入参考图") {
                                showPhoneTools = false
                                showReferenceCoachDialog = true
                            },
                            CameraToolAction("导演监看", if (directorHosting) "查看配对信息" else "局域网协作") {
                                showPhoneTools = false
                                if (directorHosting) showMonitorPairing = true else confirmDirectorHosting = true
                            },
                            CameraToolAction("取景教练", if (showFramingCoach) "已开启" else "已关闭") {
                                toggleFramingCoach()
                            },
                            CameraToolAction("拍摄模式", if (proSettings.enabled) "电影专业" else "随拍") {
                                val enabled = !proSettings.enabled
                                proSettings = proSettings.copy(enabled = enabled)
                                if (!enabled) {
                                    activeProControlTab = null
                                    aiAdviceBanner = null
                                    aiAdviceState = null
                                }
                            },
                            CameraToolAction("口令设置", if (voiceCommandEnabled) "已启用口令" else "已关闭口令") {
                                showPhoneTools = false
                                showVoiceCommandDialog = true
                            },
                            CameraToolAction("AI 看一眼", if (vlmConfig.hasValidKey) "分析当前画面" else "端侧提示") {
                                showPhoneTools = false
                                if (vlmConfig.hasValidKey) {
                                    showCloudCue = true
                                    triggerLiveAiCheck(true)
                                } else {
                                    pendingShotSuggestion = shotSuggestion
                                }
                            },
                            CameraToolAction("分镜", "选择要拍的镜头") {
                                showPhoneTools = false
                                onOpenStoryboard()
                            }
                        ),
                        details = { detailedControls() }
                    )
                }
                if (isRecording) {
                    LaunchedEffect(Unit) {
                        showPhoneTools = false
                        pendingShotSuggestion = null
                    }
                }
                if (showMonitorPairing && directorHosting) {
                    CueAlertDialog(
                        onDismissRequest = { showMonitorPairing = false },
                        title = { CueDialogTitle("导演监看配对") },
                        text = { Text(directorHostInfo + "\n请在对端的「拍剪接力 → 导演监看」中输入地址和 PIN。") },
                        confirmButton = { CuePrimaryButton("返回取景", onClick = { showMonitorPairing = false }) },
                        dismissButton = {
                            CueTextAction("停止监看", onClick = {
                                directorHosting = false
                                showMonitorPairing = false
                            })
                        }
                    )
                }
                val proposed = pendingShotSuggestion
                if (proposed != null && !isRecording) {
                    val suggestedSlot = slots.firstOrNull { it.id == proposed.slot?.id }
                    CameraNextShotDialog(
                        radar = proposed.radar,
                        director = proposed.director,
                        isRetake = proposed.isRetake,
                        recommendation = suggestedSlot?.title,
                        framingHint = proposed.framingHint,
                        canUseRecommendation = suggestedSlot != null && suggestedSlot.id != lockedSlotId,
                        basisLabel = proposed.radar.nextShotBasisLabel,
                        onFeedback = suggestedSlot?.takeUnless { proposed.isRetake }?.let { slot ->
                            { useful -> onCalibrateGapHint(ShotType.fromNameSafe(slot.shotType), useful) }
                        },
                        onUseRecommendation = {
                            suggestedSlot?.let { onLockSlot(it.id) }
                            pendingShotSuggestion = null
                        },
                        onStoryboard = {
                            pendingShotSuggestion = null
                            onOpenStoryboard()
                        },
                        onDismiss = { pendingShotSuggestion = null }
                    )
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
                if (isTablet && proSettings.enabled) {
                    proConsole()
                } else if (zoomPresets.isNotEmpty() && !useFrontCamera && !cleanViewfinder) {
                    // 纯净取景时收起缩放胶囊，保持取景画面干净；退出纯净模式后恢复
                    CameraZoomPresetsRow(
                        zoomPresets = zoomPresets,
                        minZoomRatio = minZoomRatio,
                        maxZoomRatio = maxZoomRatio,
                        currentZoomRatio = currentZoomRatio,
                        onSelectZoom = { clamped ->
                            currentZoomRatio = clamped
                            boundCamera?.cameraControl?.setZoomRatio(clamped)
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }

            // R14 停录后回顾卡：位于取景器底部、底部控制台之上（手机）或底部参数台 + 语音横幅之上（平板），
            // 不遮挡录制键 / 计时 / 镜头中心；卡片提供 试听 / 保留 / 重拍 / 跳过（必要时「静音是有意的（空镜）」）。
            val reviewForCard = postTakeReview
            if (reviewForCard != null && audioQualityResult != null) {
                val dockHeightDp = with(LocalDensity.current) { bottomDockHeightPx.toDp() }
                val tabletVoiceOffset = if (isTablet && showTabletVoiceBanner) 112.dp else 0.dp
                CaptureTakeReviewOverlay(
                    state = captureAudioQualityCard,
                    review = reviewForCard,
                    onKeep = { req -> onCaptureAudioQualityAction(CaptureAudioQualityAction.KEEP, req.clipId) },
                    onRetake = { req -> onCaptureAudioQualityAction(CaptureAudioQualityAction.RETAKE, req.clipId) },
                    onSkip = { req -> onCaptureAudioQualityAction(CaptureAudioQualityAction.SKIP, req.clipId) },
                    onMarkSilenceIntent = { req ->
                        onCaptureAudioQualityAction(CaptureAudioQualityAction.MARK_SILENCE_INTENT, req.clipId)
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 12.dp, end = 12.dp, bottom = dockHeightDp + 10.dp + tabletVoiceOffset)
                        .widthIn(max = 520.dp)
                )
            }

            // AI 取景教练 2.0 引导条：浮在底部控制区上方（按底部控制区实测高度动态避让），不遮挡缩放胶囊 / 专业参数台；
            // R14：质量助手有建议或停录回顾卡显示时让位，避免同时出现多条提示。
            if (isTablet && showFramingCoach && !cleanViewfinder && postTakeReview == null && qualityAssistantState.tip == null) {
                framingCoachState?.let { coachState ->
                    val dockHeightDp = with(LocalDensity.current) { bottomDockHeightPx.toDp() }
                    // 平板取景器左下角有导入 / 语音场记横幅时再上移约 112dp，避免两块浮层相邻重叠
                    val voiceBannerOffset = if (showTabletVoiceBanner) 112.dp else 0.dp
                    FramingCoachBar(
                        state = coachState,
                        onDisable = { toggleFramingCoach() },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .onSizeChanged { coachOverlayHeightPx = it.height }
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
            CameraTabletSideConsole(
                latestThumb = latestThumb,
                clipsCount = clips.size,
                isRecording = isRecording,
                isSaving = isSavingGuidedClip,
                isListeningVoice = isListeningVoice,
                onGoEdit = onGoEdit,
                onImport = { launchSafeGalleryPicker() },
                onToggleShutter = onToggleShutter,
                onToggleVoiceCue = onToggleVoiceCue,
                onEditNote = { showNoteDialog = true },
                onFlipCamera = { if (activeRecording == null) useFrontCamera = !useFrontCamera }
            )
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
            CameraPhoneBottomConsole(
                isImporting = isImporting,
                pendingVoiceNote = pendingVoiceNote,
                voiceStatusHint = voiceStatusHint,
                voiceEngineLabel = voiceEngineLabel,
                isListeningVoice = isListeningVoice,
                isRecording = isRecording,
                isSaving = isSavingGuidedClip,
                latestThumb = latestThumb,
                clipsCount = clips.size,
                onEditNote = { showNoteDialog = true },
                onToggleVoiceCue = onToggleVoiceCue,
                onFlipCamera = { if (activeRecording == null) useFrontCamera = !useFrontCamera },
                onToggleShutter = onToggleShutter,
                onImport = { launchSafeGalleryPicker() },
                onGoEdit = onGoEdit
            )
        }
    }

    if (showNoteDialog) {
        CameraNoteEditDialog(
            initialNote = pendingVoiceNote,
            voiceEngineLabel = voiceEngineLabel,
            lastCapturedClipId = lastCapturedClipId,
            onSave = { trimmed ->
                pendingVoiceNote = trimmed
                if (trimmed.isNotBlank()) {
                    lastCapturedClipId?.let { cid -> onAttachVoiceNote(cid, trimmed) }
                }
                voiceStatusHint = null
                showNoteDialog = false
            },
            onDismiss = { showNoteDialog = false }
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

