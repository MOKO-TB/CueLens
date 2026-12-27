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

@Composable
internal fun CameraGridAndGuidesCanvas(
    proSettings: ProCameraSettings,
    showGridAndLevel: Boolean,
    horizonAngleDeg: Float,
    showFramingCoach: Boolean,
    framingCoachState: FramingCoachState?,
    focusRingPoint: Offset?
) {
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
}

@Composable
internal fun CameraZoomPresetsRow(
    zoomPresets: List<Float>,
    minZoomRatio: Float,
    maxZoomRatio: Float,
    currentZoomRatio: Float,
    onSelectZoom: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        zoomPresets.forEach { targetZoom ->
            val clamped = targetZoom.coerceIn(minZoomRatio, maxZoomRatio)
            val active = abs(currentZoomRatio - clamped) < 0.12f
            StudioPill(
                onClick = { onSelectZoom(clamped) },
                containerColor = if (active) CueColors.InkPrimary else CueColors.HudSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 11.dp,
                verticalPadding = 5.dp,
                minTouchTarget = true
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
