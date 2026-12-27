package com.cuelens.app.ui.components

import android.content.Context
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.view.TextureView
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FaceRetouchingOff
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cuelens.app.audio.EdgeSoundSynth
import com.cuelens.app.audio.VoiceEnhanceAudioProcessor
import com.cuelens.app.audio.VoiceEnhanceDsp
import com.cuelens.app.audio.VoiceEnhancePolicy
import com.cuelens.app.audio.VoiceEnhancePreviewCache
import com.cuelens.app.cloud.ColorLutEngine
import com.cuelens.app.cloud.LocalTimelineExporter
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.EdgeFacePrivacyEngine
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.FaceRegion
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.RedactionSource
import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.model.SfxType
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.replace.PictureFitMode
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.ResolvedPictureReplacement
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

data class TimelineSegmentWindow(
    val index: Int,
    val clip: ClipEntity,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val speed: Float,
    val globalStartMs: Long,
    val globalEndMs: Long
) {
    val playbackDurationMs: Long get() = (globalEndMs - globalStartMs).coerceAtLeast(300L)
}

/**
 * 计算整片多段裁剪与变速后的时间轴分段窗口列表（与导出器精确对齐）。
 */
fun buildTimelineSegmentWindows(clips: List<ClipEntity>): List<TimelineSegmentWindow> {
    var cursorMs = 0L
    val list = ArrayList<TimelineSegmentWindow>(clips.size)
    clips.forEachIndexed { idx, clip ->
        val safeDur = clip.durationMs.coerceAtLeast(500L)
        val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else safeDur
        val safeStart = clip.trimStartMs.coerceIn(0L, (safeDur - 500L).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn((safeStart + 500L).coerceAtMost(safeDur), safeDur)
        val srcDur = (safeEnd - safeStart).coerceAtLeast(500L)
        val speed = clip.speed.coerceIn(0.5f, 2.0f)
        val playDur = (srcDur / speed).toLong().coerceAtLeast(300L)
        list.add(
            TimelineSegmentWindow(
                index = idx,
                clip = clip,
                sourceStartMs = safeStart,
                sourceEndMs = safeEnd,
                speed = speed,
                globalStartMs = cursorMs,
                globalEndMs = cursorMs + playDur
            )
        )
        cursorMs += playDur
    }
    return list
}

/**
 * Pure Studio Light 专业所见即所得实时成片监视器：
 * 支持单段与整片实时连播、变速/音量实时生效、转场叠层、画幅裁切框、BGM（含自定义配乐）降音预演、
 * 实时短音效/AI旁白同步播放、逐句双语字幕与动效卡按时间进出、端侧路人脱敏实时预览与同伴点击豁免、
 * 手动脱敏框实时预览与拖拽绘制 / 点选删除（编辑模式）。
 *
 * 成片对比相关能力：
 * - 「按住看原片」：按住按钮时暂停在当前时间位置，旁路全部成片叠加层与画面变换，直接显示同一时刻未处理原片帧
 *   （调色/LUT、亮度/暗角、转场、字幕、动效贴纸、自动/手动隐私打码、旋转/镜像/缩放/运镜与 AI 声明角标均不绘制），
 *   松开后恢复成片预览与按住前的播放状态；
 * - [muted] / [externalPlayStateRequest]：供版本 A/B 对比同时预览两侧时，保证同一时刻仅一侧有声、两端播放/暂停同步。
 */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@OptIn(UnstableApi::class)
@Composable
fun VideoClipPreviewPlayer(
    clip: ClipEntity?,
    modifier: Modifier = Modifier,
    autoPlay: Boolean = false,
    playlistClips: List<ClipEntity> = emptyList(),
    motionOverlays: List<MotionOverlayEntity> = emptyList(),
    subtitleCues: List<SubtitleCueEntity> = emptyList(),
    sfxEvents: List<SfxEventEntity> = emptyList(),
    bgmTrack: BgmTrack = BgmTrack.NONE,
    customBgmPath: String = "",
    colorLut: ColorLutPreset = ColorLutPreset.ORIGINAL,
    aspectRatio: ExportAspectRatio = ExportAspectRatio.ORIGINAL,
    blurPasserbyFaces: Boolean = false,
    aiDisclosureEnabled: Boolean = false,
    showSequenceToggle: Boolean = false,
    defaultFullSequence: Boolean = false,
    /** 单段循环播放：默认开启（循环试看）；关闭时单段播完停在末尾，供「循环试看」开关使用。 */
    loopSingleClip: Boolean = true,
    fillParentHeight: Boolean = false,
    subtitleStyle: SubtitleStylePreset = SubtitleStylePreset.CLASSIC_DARK,
    previewRevision: Int = 0,
    /** 静音模式：关闭片段原声、BGM、配音与短音效输出（A/B 对比时未被选中有声的一侧使用）。 */
    muted: Boolean = false,
    /** 后台挂起：暂停播放且不再自动播放（剪辑台打开 A/B 对比弹窗时挂起主监视器，避免多路播放器同时出声与解码）。 */
    suspendPlayback: Boolean = false,
    /** 是否显示监视器左下角「按住看原片」按钮（默认开启；版本 A/B 对比小窗可关闭）。 */
    holdOriginalEnabled: Boolean = true,
    /** 画面单击是否切换播放/暂停（版本 A/B 对比统一由外部播放控制条驱动，故关闭）。 */
    videoSurfaceTapTogglesPlayback: Boolean = true,
    /** 外部绝对播放状态请求（序号 to 是否播放），用于两端预览同步播放/暂停。 */
    externalPlayStateRequest: Pair<Int, Boolean>? = null,
    /** 端侧基础降噪(DSP)：默认关闭；开启后仅对含人声/口述的片段原声与配音生效（规则 DSP，非 AI 模型）。 */
    voiceEnhanceDspEnabled: Boolean = false,
    externalSeekRequest: Pair<Int, Long>? = null,
    externalPlayPauseToggleTick: Int = 0,
    onActiveClipChanged: ((Long) -> Unit)? = null,
    onGlobalPositionChanged: ((globalMs: Long, totalMs: Long, activeClipId: Long?, clipLocalSourceMs: Long, isPlaying: Boolean) -> Unit)? = null,
    onToggleFaceExempt: ((clipId: Long, xNorm: Float, yNorm: Float) -> Unit)? = null,
    /** 各片段已保存的手动脱敏框（按片段 id 分组），始终参与预览绘制。 */
    manualRedactionsByClip: Map<Long, List<ManualRedactionRegion>> = emptyMap(),
    /** 手动脱敏编辑模式：开启后在画面上拖拽绘制新框、点选已有框删除。 */
    redactionEditMode: Boolean = false,
    /** 新建框使用的遮盖样式。 */
    redactionEffect: RedactionEffect = RedactionEffect.MOSAIC,
    /** 新建框的时间区间（原片毫秒）；[0, 0] 表示作用于整段片段。 */
    redactionRange: Pair<Long, Long> = 0L to 0L,
    onAddManualRedactionRegion: ((clipId: Long, region: ManualRedactionRegion) -> Unit)? = null,
    onRemoveManualRedactionRegion: ((clipId: Long, regionId: String) -> Unit)? = null,
    /**
     * 待放置的敏感类别模板（进入手动脱敏编辑后由工具栏点选）：非空时在画面上点按空白处即按真实像素宽高比
     * 生成该类别的模板框（[SensitiveRedactionRules.templateRegion]）并回调 [onAddManualRedactionRegion]。
     */
    templateCategory: SensitiveCategory? = null,
    /** 模板框放置成功后的回调（用于取消待放置状态）。 */
    onTemplatePlaced: (() -> Unit)? = null,
    /**
     * 任务卡 07 · 只换画面、保留原声：与导出器 / 发布前检查共用同一份 [ResolvedPictureReplacement] 映射。
     * 进入目标成片区间时在画面上叠加补充片画面（静音），主片播放器不停、原声继续，字幕 / 动效继续绘制；
     * 补充画面只绘制其自身脱敏框，主片遮罩在该区间隐藏；按住「看原片」时旁路换画面，直接显示原主片画面。
     */
    pictureReplacements: List<ResolvedPictureReplacement> = emptyList(),
    /** 敏感信息自动脱敏总开关（决定补充画面自身自动敏感框是否绘制，与导出同一规则）。 */
    sensitiveRedactionEnabled: Boolean = true,
    /** 点按「返回原画面」：回调当前正在生效的换画面关联 id（由外层移除关联并记一次撤销）。 */
    onReturnOriginalForReplacement: ((String) -> Unit)? = null,
    /** 单镜草稿试放沿用整片映射，隐藏不适用的单段切换和序号。 */
    compactReplacementPreview: Boolean = false,
    // A jump from caption review is always in film time, even if the user was in single mode.
    sequenceFocusTick: Int = 0
) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    var fullSequenceMode by remember(defaultFullSequence, sequenceFocusTick) { mutableStateOf(defaultFullSequence) }
    var activeIndex by remember { mutableIntStateOf(0) }
    var playbackPosMs by remember { mutableLongStateOf(0L) }
    // 任务卡 07：整片全局成片位置（由 40ms 循环更新，供换画面映射命中与补充画面同步）
    var currentGlobalMs by remember { mutableLongStateOf(0L) }
    var suppLoadedId by remember { mutableStateOf<String?>(null) }
    var renderedSupplement by remember { mutableStateOf<String?>(null) }
    var suppPreviewError by remember { mutableStateOf<String?>(null) }
    val suppFaceCache = remember { mutableStateMapOf<String, List<FaceRegion>>() }
    val suppVideoAspect = remember { mutableStateMapOf<String, Float>() }
    // 按住看原片：是否正按住 + 按住前是否在播放（松开后据此恢复播放状态）
    var holdingOriginal by remember { mutableStateOf(false) }
    var resumePlaybackAfterHold by remember { mutableStateOf(false) }
    // P04：剪辑监视器播放中自动收起次要控件；点击画面唤回（通过 tick 重置收起计时）
    var monitorChromeRevealed by remember { mutableStateOf(true) }
    var monitorChromeTick by remember { mutableIntStateOf(0) }

    val validPlaylist = remember(playlistClips) {
        playlistClips.filter { it.includeInEdit && File(it.filePath).exists() }
    }
    val segments = remember(validPlaylist) { buildTimelineSegmentWindows(validPlaylist) }
    // 与时间线标尺 / 时间码共用同一总时长与舍入规则（NleTimelineFormat）
    val totalSequenceMs = remember(segments) { NleTimelineFormat.sequenceTotalMs(segments.lastOrNull()?.globalEndMs) }
    val effectiveSequenceMode = (compactReplacementPreview || (showSequenceToggle && fullSequenceMode)) && validPlaylist.isNotEmpty()

    // 端侧基础降噪(DSP)：预览原声链路的零延迟 AudioProcessor（默认关闭 → 逐字节透传）
    val dspProcessor = remember { VoiceEnhanceAudioProcessor(enabled = false) }
    val exoPlayer = remember(context) { buildPreviewExoPlayer(context, dspProcessor) }
    val bgmPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }
    val voPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    // 任务卡 07：补充画面独立静音播放器（仅在换画面区间显示；主片播放器继续保持原声与时间线推进）。
    // 补充片在预览中只取视频轨（解码层禁用音轨，避免占用音频通道 / 与主片原声混音；导出同样 removeAudio 静音）。
    val suppPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_OFF
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
        }
    }
    val activeSfxPlayer = remember { mutableStateOf<MediaPlayer?>(null) }
    val firedSfxKeys = remember { mutableSetOf<String>() }
    val faceCache = remember { mutableStateMapOf<Long, List<FaceRegion>>() }

    val latestPlaylist by rememberUpdatedState(validPlaylist)
    val latestEffectiveSeq by rememberUpdatedState(effectiveSequenceMode)
    val latestSingleClip by rememberUpdatedState(clip)
    val latestBgmTrack by rememberUpdatedState(bgmTrack)
    val latestCustomBgmPath by rememberUpdatedState(customBgmPath)
    val latestMuted by rememberUpdatedState(muted)
    val latestSuspendPlayback by rememberUpdatedState(suspendPlayback)
    val latestHoldingOriginal by rememberUpdatedState(holdingOriginal)
    val latestPictureReplacements by rememberUpdatedState(pictureReplacements)

    fun applyClipParams(target: ClipEntity?) {
        val spd = (target?.speed ?: 1.0f).coerceIn(0.5f, 2.0f)
        val vol = (target?.volumeGain ?: 1.0f).coerceIn(0f, 1.5f)
        runCatching {
            exoPlayer.setPlaybackParameters(PlaybackParameters(spd))
            // 静音模式（A/B 对比中未被选中有声的一侧）：原声音量置 0
            exoPlayer.volume = if (latestMuted) 0f else vol.coerceIn(0f, 1f)
        }
    }

    fun syncBgmAndVo(playingNow: Boolean, currentClip: ClipEntity?) {
        val hasBgm = (latestCustomBgmPath.isNotBlank() && File(latestCustomBgmPath).exists()) ||
            latestBgmTrack != BgmTrack.NONE
        val audible = playingNow && !latestMuted
        if (!latestEffectiveSeq || !hasBgm) {
            if (bgmPlayer.isPlaying) bgmPlayer.pause()
        } else {
            val hasSpeech = currentClip != null &&
                (currentClip.voiceNote.isNotBlank() || currentClip.shotType == ShotType.TALKING.name || currentClip.voiceoverPath.isNotBlank())
            bgmPlayer.volume = if (hasSpeech) 0.14f else 0.44f
            if (audible) {
                if (!bgmPlayer.isPlaying) bgmPlayer.play()
            } else {
                if (bgmPlayer.isPlaying) bgmPlayer.pause()
            }
        }
        if (!audible && voPlayer.isPlaying) {
            voPlayer.pause()
        }
    }

    DisposableEffect(exoPlayer, bgmPlayer, voPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                val curClip = if (latestEffectiveSeq) {
                    latestPlaylist.getOrNull(exoPlayer.currentMediaItemIndex)
                } else latestSingleClip
                applyClipParams(curClip)
                syncBgmAndVo(playing, curClip)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = exoPlayer.currentMediaItemIndex
                activeIndex = idx
                firedSfxKeys.clear()
                val cur = if (latestEffectiveSeq) latestPlaylist.getOrNull(idx) else latestSingleClip
                applyClipParams(cur)
                if (latestEffectiveSeq && cur != null) {
                    onActiveClipChanged?.invoke(cur.id)
                }
                syncBgmAndVo(exoPlayer.isPlaying, cur)
            }
        }
        exoPlayer.addListener(listener)
        val suppListener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                renderedSupplement = suppPlayer.currentMediaItem?.mediaId
            }

            override fun onPlayerError(error: PlaybackException) {
                suppPreviewError = error.message ?: error.errorCodeName
            }
        }
        suppPlayer.addListener(suppListener)
        onDispose {
            suppPlayer.removeListener(suppListener)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
            bgmPlayer.release()
            voPlayer.release()
            suppPlayer.release()
            runCatching { activeSfxPlayer.value?.release() }
        }
    }

    // AI 一键剪辑完成后自动切到整片模式并从头播放成片效果（后台挂起或被静音时只同步时间线不自动播放）
    LaunchedEffect(previewRevision) {
        if (previewRevision > 0 && showSequenceToggle && validPlaylist.isNotEmpty()) {
            fullSequenceMode = true
            firedSfxKeys.clear()
            if (exoPlayer.mediaItemCount > 0) {
                runCatching {
                    exoPlayer.seekTo(0, 0L)
                    bgmPlayer.seekTo(0L)
                    if (!latestSuspendPlayback && !latestMuted) exoPlayer.play()
                }
            }
        }
    }

    // 后台挂起：A/B 对比弹窗打开期间主监视器暂停，避免多路播放器同时解码与出声
    LaunchedEffect(suspendPlayback) {
        if (suspendPlayback) {
            if (exoPlayer.isPlaying) runCatching { exoPlayer.pause() }
            if (bgmPlayer.isPlaying) runCatching { bgmPlayer.pause() }
            if (voPlayer.isPlaying) runCatching { voPlayer.pause() }
            runCatching { activeSfxPlayer.value?.pause() }
        }
    }

    // 外部播放/暂停联动按钮
    LaunchedEffect(externalPlayPauseToggleTick) {
        if (externalPlayPauseToggleTick > 0) {
            runCatching {
                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
            }
        }
    }

    // 外部绝对播放状态请求：A/B 对比时由统一控制条同时驱动两端播放或暂停
    LaunchedEffect(externalPlayStateRequest) {
        val req = externalPlayStateRequest ?: return@LaunchedEffect
        runCatching {
            if (req.second) {
                if (exoPlayer.mediaItemCount > 0 && !latestSuspendPlayback) exoPlayer.play()
            } else {
                exoPlayer.pause()
            }
        }
    }


    // 加载官方 BGM 或用户导入自定义 BGM
    LaunchedEffect(bgmTrack, customBgmPath, effectiveSequenceMode) {
        val customFile = if (customBgmPath.isNotBlank()) File(customBgmPath) else null
        val customReady = customFile != null && customFile.exists() && customFile.length() > 0L
        val resId = LocalTimelineExporter.resolveBgmResId(bgmTrack)
        if (!effectiveSequenceMode || (!customReady && resId == null)) {
            runCatching {
                bgmPlayer.stop()
                bgmPlayer.clearMediaItems()
            }
        } else {
            val uri = if (customReady && customFile != null) {
                Uri.fromFile(customFile)
            } else {
                Uri.parse("android.resource://${context.packageName}/$resId")
            }
            runCatching {
                bgmPlayer.setMediaItem(MediaItem.fromUri(uri))
                bgmPlayer.prepare()
            }
            syncBgmAndVo(exoPlayer.isPlaying, validPlaylist.getOrNull(activeIndex))
        }
    }

    val playlistSignature = remember(validPlaylist) {
        validPlaylist.joinToString("|") {
            "${it.id}:${it.trimStartMs}:${it.trimEndMs}:${it.speed}:${it.volumeGain}:${it.transitionType}"
        }
    }
    // 整片连播模式下不使用单段片段作为重载键：播放跨越片段边界时调用方会同步选中当前片段（clip 变化），
    // 若因此重建播放列表会把整片播放重置回 0:00；单段模式仍随 clip 变化重载。
    val singleClipKey = if (effectiveSequenceMode) null else clip?.id
    val singleClipPath = if (effectiveSequenceMode) null else clip?.filePath
    val singleClipTrimStart = if (effectiveSequenceMode) null else clip?.trimStartMs
    val singleClipTrimEnd = if (effectiveSequenceMode) null else clip?.trimEndMs
    LaunchedEffect(effectiveSequenceMode, playlistSignature, singleClipKey, singleClipPath, singleClipTrimStart, singleClipTrimEnd, loopSingleClip) {
        if (effectiveSequenceMode) {
            val items = validPlaylist.map { buildClippedMediaItem(it) }
            activeIndex = 0
            runCatching {
                exoPlayer.repeatMode = Player.REPEAT_MODE_ALL
                exoPlayer.setMediaItems(items)
                exoPlayer.prepare()
                applyClipParams(validPlaylist.firstOrNull())
                exoPlayer.playWhenReady = (autoPlay || previewRevision > 0) && !latestSuspendPlayback && !latestMuted
                bgmPlayer.seekTo(0L)
            }
        } else {
            if (clip == null || !File(clip.filePath).exists()) {
                runCatching {
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                }
                return@LaunchedEffect
            }
            runCatching {
                exoPlayer.repeatMode = if (loopSingleClip) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                exoPlayer.setMediaItem(buildClippedMediaItem(clip))
                exoPlayer.prepare()
                applyClipParams(clip)
                exoPlayer.playWhenReady = autoPlay && !latestSuspendPlayback && !latestMuted
            }
        }
    }

    // 外部时间尺拖拽/点击 Seek
    LaunchedEffect(externalSeekRequest) {
        val req = externalSeekRequest ?: return@LaunchedEffect
        val targetGlobalMs = req.second.coerceAtLeast(0L)
        if (!effectiveSequenceMode || segments.isEmpty()) {
            runCatching { exoPlayer.seekTo(targetGlobalMs.coerceAtLeast(0L)) }
            playbackPosMs = targetGlobalMs
            return@LaunchedEffect
        }
        // 片段区间按左闭右开匹配：两个片段的交界时刻（后一段的起点）落到后一段，保证章节 / 导演笔记定位精确到片段起点；
        // 整片末尾（totalSequenceMs）没有右开区间覆盖，仍回退到末段。
        val targetSeg = segments.firstOrNull { targetGlobalMs >= it.globalStartMs && targetGlobalMs < it.globalEndMs }
            ?: segments.last()
        val offsetInSegPlayMs = (targetGlobalMs - targetSeg.globalStartMs).coerceAtLeast(0L)
        val sourceSeekMs = (offsetInSegPlayMs * targetSeg.speed).toLong()
            .coerceIn(0L, (targetSeg.sourceEndMs - targetSeg.sourceStartMs).coerceAtLeast(0L))
        activeIndex = targetSeg.index
        runCatching {
            exoPlayer.seekTo(targetSeg.index, sourceSeekMs)
            val bgmDur = bgmPlayer.duration
            if (bgmDur > 0L) {
                bgmPlayer.seekTo(targetGlobalMs % bgmDur)
            }
        }
        playbackPosMs = sourceSeekMs
        onActiveClipChanged?.invoke(targetSeg.clip.id)
    }

    val displayedClip = if (effectiveSequenceMode) {
        validPlaylist.getOrNull(activeIndex) ?: validPlaylist.firstOrNull()
    } else {
        clip
    }

    // 单段模式也支持实时响应速度/音量调整
    LaunchedEffect(displayedClip?.id, displayedClip?.speed, displayedClip?.volumeGain, muted) {
        applyClipParams(displayedClip)
    }

    // 静音切换即时生效（版本 A/B 对比：未被选中有声的一侧不输出原声 / BGM / 配音 / 音效）
    LaunchedEffect(muted) {
        applyClipParams(displayedClip)
        syncBgmAndVo(exoPlayer.isPlaying, displayedClip)
    }

    // 按住看原片：按住瞬间记录播放状态并暂停（保持当前时间位置，不做任何 seek）；
    // 松开后恢复成片叠加层，并按按住前的播放状态继续播放或保持暂停。
    LaunchedEffect(holdingOriginal) {
        if (holdingOriginal) {
            resumePlaybackAfterHold = exoPlayer.isPlaying
            if (exoPlayer.isPlaying) runCatching { exoPlayer.pause() }
            if (bgmPlayer.isPlaying) runCatching { bgmPlayer.pause() }
            if (voPlayer.isPlaying) runCatching { voPlayer.pause() }
            runCatching { activeSfxPlayer.value?.pause() }
        } else {
            val resume = resumePlaybackAfterHold
            resumePlaybackAfterHold = false
            if (resume) runCatching { exoPlayer.play() }
        }
    }

    // 切换片段或单段/整片模式时自动退出「原片」状态，避免状态残留
    LaunchedEffect(displayedClip?.id, effectiveSequenceMode) {
        if (holdingOriginal) holdingOriginal = false
    }

    // 端侧基础降噪(DSP)：仅对含人声/口述的片段原声生效；切换片段或开关时重置噪音底与增益状态；
    // 按住看原片（旁路成片音效链）与静音时不启用
    LaunchedEffect(
        voiceEnhanceDspEnabled,
        muted,
        holdingOriginal,
        displayedClip?.id,
        displayedClip?.voiceNote,
        displayedClip?.subtitleDraft,
        displayedClip?.shotType,
        displayedClip?.voiceoverPath
    ) {
        val dc = displayedClip
        dspProcessor.requestReset()
        dspProcessor.enabled = voiceEnhanceDspEnabled && !muted && !holdingOriginal &&
            dc != null && VoiceEnhancePolicy.clipHasSpeech(dc)
    }

    // AI 配音轨道随当前片段自动播放；开启端侧基础降噪(DSP) 时播放缓存中的增强版 WAV（失败回退原文件）
    LaunchedEffect(
        displayedClip?.id,
        displayedClip?.voiceoverPath,
        isPlaying,
        effectiveSequenceMode,
        voiceEnhanceDspEnabled,
        muted
    ) {
        val voPath = displayedClip?.voiceoverPath.orEmpty()
        if (isPlaying && !muted && voPath.isNotBlank() && File(voPath).exists()) {
            val playPath = if (voiceEnhanceDspEnabled) {
                withContext(Dispatchers.IO) {
                    VoiceEnhancePreviewCache.enhancedWav(context, voPath)?.absolutePath
                } ?: voPath
            } else {
                voPath
            }
            runCatching {
                voPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(playPath))))
                voPlayer.prepare()
                voPlayer.playWhenReady = true
            }
        } else {
            runCatching {
                voPlayer.stop()
                voPlayer.clearMediaItems()
            }
        }
    }

    // 端侧路人脱敏实时预览异步缓存
    LaunchedEffect(blurPasserbyFaces, displayedClip?.id, displayedClip?.exemptFaceCentersJson) {
        val dc = displayedClip ?: return@LaunchedEffect
        if (!blurPasserbyFaces || !File(dc.filePath).exists()) return@LaunchedEffect
        val endMs = if (dc.trimEndMs > 0L) dc.trimEndMs else dc.durationMs
        val exempt = EdgeFacePrivacyEngine.parseExemptCenters(dc.exemptFaceCentersJson)
        val (faces, _) = withContext(Dispatchers.IO) {
            EdgeFacePrivacyEngine.detectFacesInVideo(
                filePath = dc.filePath,
                trimStartMs = dc.trimStartMs,
                trimEndMs = endMs,
                exemptCenters = exempt
            )
        }
        faceCache[dc.id] = faces
    }

    // 各片段原片画幅（宽/高，已含旋转元数据）：用于把归一化脱敏框精确映射到预览画面
    val videoAspectById = remember { mutableStateMapOf<Long, Float>() }
    LaunchedEffect(displayedClip?.id, displayedClip?.filePath) {
        val dc = displayedClip ?: return@LaunchedEffect
        val path = dc.filePath
        if (path.isBlank() || !File(path).exists()) return@LaunchedEffect
        val aspect = withContext(Dispatchers.IO) { resolveVideoAspect(path) }
        if (aspect > 0f) videoAspectById[dc.id] = aspect
    }

    // 手动脱敏编辑模式：拖拽绘制的起点 / 当前点（视图像素）
    var redactDragStart by remember { mutableStateOf<Offset?>(null) }
    var redactDragCurrent by remember { mutableStateOf<Offset?>(null) }

    // 40ms 播放头高频循环：驱动时间线游标、转场叠层、动态字幕/动效、实时短音效触发
    LaunchedEffect(exoPlayer, isPlaying, displayedClip?.id, effectiveSequenceMode, segments, sfxEvents) {
        while (true) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            playbackPosMs = pos
            val curSeg = if (effectiveSequenceMode) segments.getOrNull(activeIndex) else null
            val dc = curSeg?.clip ?: displayedClip
            val speed = (dc?.speed ?: 1.0f).coerceIn(0.5f, 2.0f)
            val globalPos = if (curSeg != null) {
                curSeg.globalStartMs + (pos / speed).toLong()
            } else {
                (pos / speed).toLong()
            }
            val clipSourcePos = (dc?.trimStartMs ?: 0L) + pos
            currentGlobalMs = globalPos
            // 任务卡 07：换画面区间内主片播放器不停；补充画面静音播放器跟随主片全局位置（1× 源时间），
            // 进入区间时由独立 LaunchedEffect 加载与对齐，这里做漂移 >150ms 的纠偏与播放 / 暂停同步。
            val activeMap = if (!latestHoldingOriginal && effectiveSequenceMode && curSeg != null) {
                latestPictureReplacements.firstOrNull { r ->
                    r.status == ReplacementStatus.VALID && r.mainClipId == curSeg.clip.id &&
                        globalPos >= r.globalOutputStartMs && globalPos < r.globalOutputEndMs
                }
            } else null
            if (activeMap != null && suppLoadedId == activeMap.associationId) {
                val expected = activeMap.playbackOffsetMs(globalPos)
                runCatching {
                    // 仅在已准备好后做播放同步与漂移纠偏；准备 / 缓冲期间反复 seekTo 会让解码器一直重定位（黑屏）。
                    if (isPlaying) {
                        if (suppPlayer.playbackState == Player.STATE_READY) {
                            if (!suppPlayer.isPlaying) suppPlayer.play()
                            if (abs(suppPlayer.currentPosition - expected) > 350L) {
                                suppPlayer.seekTo(expected)
                            }
                        }
                    } else {
                        if (suppPlayer.isPlaying) suppPlayer.pause()
                        if (suppPlayer.playbackState == Player.STATE_READY &&
                            abs(suppPlayer.currentPosition - expected) > 40L) {
                            suppPlayer.seekTo(expected)
                        }
                    }
                }
            }
            onGlobalPositionChanged?.invoke(
                globalPos,
                if (effectiveSequenceMode) totalSequenceMs else ((dc?.let {
                    val e = if (it.trimEndMs > 0L) it.trimEndMs else it.durationMs
                    ((e - it.trimStartMs).coerceAtLeast(500L) / speed).toLong()
                }) ?: 0L),
                dc?.id,
                clipSourcePos,
                isPlaying
            )

            // 触发当前时间点短音效（静音或按住看原片时不触发）
            if (isPlaying && dc != null && !latestMuted && !latestHoldingOriginal) {
                val clipSfx = sfxEvents.filter { it.clipId == dc.id }
                clipSfx.forEach { ev ->
                    val key = "${dc.id}_${ev.id}"
                    if (key !in firedSfxKeys && abs(pos - ev.atOffsetMs) <= 130L) {
                        firedSfxKeys.add(key)
                        playSynthesizedSfx(context, SfxType.fromNameSafe(ev.sfxType), activeSfxPlayer)
                    }
                }
            }
            delay(if (isPlaying) 40L else 180L)
        }
    }

    val clipCues = remember(displayedClip?.id, subtitleCues) {
        displayedClip?.let { dc ->
            subtitleCues.filter { it.clipId == dc.id && (it.textZh.isNotBlank() || it.textEn.isNotBlank()) }
                .sortedBy { it.startMs }
        }.orEmpty()
    }
    val clipTimeMs = (displayedClip?.trimStartMs ?: 0L) + playbackPosMs
    // playbackPosMs is already source time. Do not apply the playback speed twice,
    // or show the first/last caption in silent gaps just because the player is paused.
    val activeCueIndex = com.cuelens.app.cloud.OverlayTimebase.activeCueIndex(
        clipCues, trimStartMs = 0L, clipGlobalStartMs = 0L, presentationTimeUs = clipTimeMs * 1000L
    ) ?: -1
    val activeCue = clipCues.getOrNull(activeCueIndex)

    // 按当前片段内真实时间戳显示动效卡
    val activeMotion = remember(displayedClip?.id, motionOverlays, playbackPosMs, isPlaying) {
        val dc = displayedClip ?: return@remember null
        val list = motionOverlays.filter { it.clipId == dc.id }
        if (list.isEmpty()) return@remember null
        if (!isPlaying && playbackPosMs < 50L) {
            list.firstOrNull()
        } else {
            list.firstOrNull { m ->
                playbackPosMs in m.startOffsetMs..(m.startOffsetMs + m.durationMs.coerceAtLeast(600L))
            }
        }
    }

    // 实时转场计算
    val transitionAlphaAndColor = remember(displayedClip?.id, displayedClip?.transitionType, playbackPosMs, isPlaying) {
        val dc = displayedClip ?: return@remember (0f to Color.Black)
        val tr = ClipTransition.fromNameSafe(dc.transitionType)
        if (tr == ClipTransition.NONE || !isPlaying) return@remember (0f to Color.Black)
        val endMs = if (dc.trimEndMs > 0L) dc.trimEndMs else dc.durationMs
        val durMs = (endMs - dc.trimStartMs).coerceAtLeast(500L)
        val fadeMs = (tr.durationMs * dc.speed.coerceIn(0.5f, 2.0f)).toLong().coerceIn(120L, durMs / 2L)
        when (tr) {
            ClipTransition.NONE -> 0f to Color.Black
            ClipTransition.FADE_BLACK -> {
                val a = when {
                    playbackPosMs < fadeMs -> (1f - playbackPosMs.toFloat() / fadeMs).coerceIn(0f, 1f)
                    playbackPosMs > durMs - fadeMs / 2L -> ((playbackPosMs - (durMs - fadeMs / 2L)).toFloat() / (fadeMs / 2f).coerceAtLeast(1f) * 0.85f).coerceIn(0f, 0.85f)
                    else -> 0f
                }
                a to Color.Black
            }
            ClipTransition.FLASH_WHITE -> {
                val a = if (playbackPosMs < fadeMs) ((1f - playbackPosMs.toFloat() / fadeMs) * 0.95f).coerceIn(0f, 0.95f) else 0f
                a to Color.White
            }
            ClipTransition.CROSS_DISSOLVE -> {
                val a = when {
                    playbackPosMs < fadeMs -> ((1f - playbackPosMs.toFloat() / fadeMs) * 0.65f).coerceIn(0f, 0.65f)
                    playbackPosMs > durMs - fadeMs -> ((playbackPosMs - (durMs - fadeMs)).toFloat() / fadeMs.coerceAtLeast(1L) * 0.55f).coerceIn(0f, 0.55f)
                    else -> 0f
                }
                a to Color.Black
            }
        }
    }

    val hasMedia = displayedClip != null && File(displayedClip.filePath).exists()
    // 按住看原片：仅在有可播放画面时进入原片模式（旁路全部成片叠加层与画面变换）
    val originalMode = holdingOriginal && hasMedia

    // 任务卡 07：当前全局时刻命中的有效换画面映射（与导出器 / 发布前检查共用同一份 ResolvedPictureReplacement）。
    // 原片模式（按住看原片）与主片脱敏编辑模式下旁路换画面，直接显示 / 编辑原主片画面。
    val activeSeg = if (effectiveSequenceMode) segments.getOrNull(activeIndex) else null
    val activeReplacement: ResolvedPictureReplacement? =
        if (!originalMode && !redactionEditMode && effectiveSequenceMode && activeSeg != null) {
            pictureReplacements.firstOrNull { r ->
                r.status == ReplacementStatus.VALID && r.mainClipId == activeSeg.clip.id &&
                    currentGlobalMs >= r.globalOutputStartMs && currentGlobalMs < r.globalOutputEndMs
            }
        } else null
    val activeReplacementSourceMs = activeReplacement?.supplementSourceMs(currentGlobalMs) ?: 0L
    val activeReplacementId = activeReplacement?.associationId

    // 补充画面静音播放器：进入 / 离开换画面区间时加载或清空（不触碰主片播放器与其原声）
    LaunchedEffect(activeReplacementId, activeReplacement?.supplementClip?.filePath,
        activeReplacement?.effectiveSourceStartMs, activeReplacement?.effectiveSourceEndMs) {
        renderedSupplement = null
        val r = activeReplacement
        val supp = r?.supplementClip
        if (r == null || supp == null) {
            suppLoadedId = null
            runCatching {
                suppPlayer.stop()
                suppPlayer.clearMediaItems()
            }
            return@LaunchedEffect
        }
        suppPreviewError = null
        runCatching {
            val builder = MediaItem.Builder().setMediaId(r.associationId).setUri(Uri.fromFile(File(supp.filePath)))
            val srcStart = r.effectiveSourceStartMs.coerceAtLeast(0L)
            val srcEnd = r.effectiveSourceEndMs.coerceAtLeast(srcStart + 1L)
            if (srcStart > 0L || srcEnd < supp.durationMs) {
                builder.setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(srcStart)
                        .setEndPositionMs(srcEnd)
                        .build()
                )
            }
            suppPlayer.setMediaItem(builder.build())
            suppPlayer.prepare()
            suppLoadedId = r.associationId
        }.onFailure {
            suppLoadedId = null
            suppPreviewError = it.message ?: "无法读取补充画面"
        }
    }

    // 与主片播放 / 暂停、全局播放头同步（同一份映射 → 补充画面只显示目标时段）
    LaunchedEffect(activeReplacementId, suppLoadedId, isPlaying) {
        val r = activeReplacement ?: return@LaunchedEffect
        if (suppLoadedId != r.associationId) return@LaunchedEffect
        val expected = r.playbackOffsetMs(currentGlobalMs)
        runCatching {
            // 进入区间只定位一次；若尚未准备好会由 ExoPlayer 在 READY 后从该位置起播
            if (!isPlaying || suppPlayer.currentPosition == 0L) suppPlayer.seekTo(expected)
            if (isPlaying && exoPlayer.isPlaying) suppPlayer.play() else suppPlayer.pause()
        }
    }

    // 补充片自己的脱敏框与路人人脸（仅使用补充片自身数据，绝不复用主片遮罩）
    LaunchedEffect(activeReplacementId, blurPasserbyFaces) {
        val r = activeReplacement ?: return@LaunchedEffect
        val supp = r.supplementClip ?: return@LaunchedEffect
        if (blurPasserbyFaces && File(supp.filePath).exists()) {
            val exempt = EdgeFacePrivacyEngine.parseExemptCenters(supp.exemptFaceCentersJson)
            val (faces, _) = withContext(Dispatchers.IO) {
                EdgeFacePrivacyEngine.detectFacesInVideo(
                    filePath = supp.filePath,
                    trimStartMs = r.effectiveSourceStartMs,
                    trimEndMs = r.effectiveSourceEndMs,
                    exemptCenters = exempt
                )
            }
            suppFaceCache[r.associationId] = faces.filter { it.isPasserby }
        }
        if (File(supp.filePath).exists()) {
            val aspect = withContext(Dispatchers.IO) { resolveVideoAspect(supp.filePath) }
            if (aspect > 0f) suppVideoAspect[r.associationId] = aspect
        }
    }

    val frameAspectModifier = when (aspectRatio) {
        ExportAspectRatio.PORTRAIT_9_16 -> Modifier.fillMaxHeight().aspectRatio(9f / 16f)
        ExportAspectRatio.SOCIAL_3_4 -> Modifier.fillMaxHeight().aspectRatio(3f / 4f)
        ExportAspectRatio.SQUARE_1_1 -> Modifier.fillMaxHeight().aspectRatio(1f)
        ExportAspectRatio.LANDSCAPE_16_9, ExportAspectRatio.ORIGINAL -> Modifier.fillMaxSize()
    }

    val rootModifier = if (fillParentHeight) {
        modifier.fillMaxSize()
    } else {
        modifier.fillMaxWidth().aspectRatio(16f / 9f)
    }

    BoxWithConstraints(
        modifier = rootModifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (hasMedia) Color(0xFF0E1015) else CueColors.SurfaceMuted)
            .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(20.dp)),
        contentAlignment = Alignment.Center
    ) {
        val dc = displayedClip
        val zhSub = (activeCue?.textZh ?: dc?.subtitleDraft?.takeIf { clipCues.isEmpty() }).orEmpty().trim()
        val enSub = (activeCue?.textEn ?: dc?.subtitleEn?.takeIf { clipCues.isEmpty() }).orEmpty().trim()
        // Keep the transport fixed across cue boundaries, clip changes and play/pause.
        val bottomTransport = showSequenceToggle && maxWidth >= 260.dp && maxHeight >= 140.dp &&
            !redactionEditMode
        val fontScale = LocalDensity.current.fontScale
        // 嵌套布局作用域内不能隐式访问外层 BoxWithConstraintsScope 的 maxWidth / maxHeight，先取到局部变量。
        val monitorWidthDp = maxWidth
        val monitorHeightDp = maxHeight
        // P04：剪辑监视器播放中约 2.8 秒后自动收起次要控件（单段/整片切换与成片信息 chip）；
        // 隐私状态、换画面提示、AI 角标、按住看原片、播放/暂停与字幕不受影响。点击画面可重新唤回。
        val monitorChromeCollapsed = PreviewMonitorLayout.autoCollapseApplies(
            isPlaying = isPlaying,
            monitorMode = bottomTransport,
            holdingOriginal = holdingOriginal,
            redactionEditMode = redactionEditMode,
            chromeRevealed = monitorChromeRevealed
        )
        val infoChromeVisible = !monitorChromeCollapsed
        LaunchedEffect(isPlaying, bottomTransport, holdingOriginal, redactionEditMode, monitorChromeTick) {
            if (isPlaying && bottomTransport && !holdingOriginal && !redactionEditMode) {
                monitorChromeRevealed = true
                delay(2800L)
                monitorChromeRevealed = false
            } else {
                monitorChromeRevealed = true
            }
        }
        // 点击画面：播放中且次要控件已收起时先唤回控件（不打断播放）；否则沿用点击切换播放/暂停。
        val latestSurfaceTap = rememberUpdatedState<() -> Unit>({
            if (isPlaying && bottomTransport && !monitorChromeRevealed && !holdingOriginal && !redactionEditMode) {
                monitorChromeTick += 1
            } else if (exoPlayer.isPlaying) {
                exoPlayer.pause()
            } else {
                exoPlayer.play()
            }
        })
        if (!hasMedia || dc == null) {
            Text(
                text = "点击下方任意片段或执行 AI 剪辑，即可在此实时观看成片效果",
                fontSize = 12.sp,
                color = CueColors.InkSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp)
            )
        } else {
            val dcEndMs = if (dc.trimEndMs > 0L) dc.trimEndMs else dc.durationMs.coerceAtLeast(1000L)
            val dcDurMs = (dcEndMs - dc.trimStartMs).coerceAtLeast(500L)
            val kbProgress = ((playbackPosMs - dc.trimStartMs).toFloat() / dcDurMs.toFloat()).coerceIn(0f, 1f)
            val kbMode = KenBurnsMode.fromNameSafe(dc.kenBurnsMode)
            val (kbScale, kbShiftX) = when (kbMode) {
                KenBurnsMode.NONE -> 1f to 0f
                KenBurnsMode.ZOOM_IN -> (1f + 0.14f * kbProgress) to 0f
                KenBurnsMode.ZOOM_OUT -> (1.14f - 0.14f * kbProgress) to 0f
                KenBurnsMode.PAN_LEFT -> 1.12f to (-28f * kbProgress)
                KenBurnsMode.PAN_RIGHT -> 1.12f to (28f * kbProgress)
            }
            val effScale = dc.scaleZoom.coerceIn(0.8f, 2.2f) * kbScale
            val effScaleX = effScale * if (dc.mirrorHorizontal) -1f else 1f
            val needsTransform = dc.rotationDeg != 0 || dc.mirrorHorizontal ||
                abs(effScale - 1f) > 0.005f || abs(kbShiftX) > 0.5f

            // 按选定目标画幅居中裁切预览（9:16 / 3:4 在 16:9 监视台内带左右暗角衬底）；
            // 原片模式不套用成片画幅裁切，按原始宽高比完整显示未处理原片帧
            Box(
                modifier = (if (originalMode) Modifier.fillMaxSize() else frameAspectModifier)
                    .clip(RoundedCornerShape(if (aspectRatio == ExportAspectRatio.ORIGINAL || aspectRatio == ExportAspectRatio.LANDSCAPE_16_9) 0.dp else 10.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = if (aspectRatio == ExportAspectRatio.ORIGINAL) {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT
                            } else {
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            }
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            player = exoPlayer
                        }
                    },
                    update = { pv ->
                        pv.player = exoPlayer
                        // 原片模式始终按 FIT 完整显示原帧，不裁切不变形
                        pv.resizeMode = if (originalMode || aspectRatio == ExportAspectRatio.ORIGINAL) {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                        } else {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .let { mod ->
                            // 原片模式旁路旋转 / 镜像 / 缩放 / Ken Burns 运镜变换
                            if (needsTransform && !originalMode) {
                                mod.graphicsLayer {
                                    rotationZ = dc.rotationDeg.toFloat()
                                    scaleX = effScaleX
                                    scaleY = effScale
                                    translationX = kbShiftX
                                }
                            } else mod
                        }
                        .let { mod ->
                            if (videoSurfaceTapTogglesPlayback) {
                                mod.clickable { latestSurfaceTap.value() }
                            } else mod
                        }
                )

                // 任务卡 07：换画面区间内叠加补充画面（静音、只应用补充片自身脱敏）；主片播放器仍在下面继续走时间与原声
                if (activeReplacement != null) {
                    val r = activeReplacement
                    val fitMode = r.supplementFitMode
                    val overlayAspect = suppVideoAspect[r.associationId] ?: (16f / 9f)
                    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                        // 用 TextureView 而非 SurfaceView：主片播放器已是 SurfaceView（位于窗口下层），
                        // 叠加的补充画面必须与 Compose 叠层同层合成，否则会出现“黑色遮罩 + 看不到补充画面”。
                        key(r.associationId, overlayAspect, fitMode) {
                            AndroidView(
                                factory = { ctx ->
                                    TextureView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        suppPlayer.setVideoTextureView(this)
                                        addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                            applySupplementTextureTransform(v as TextureView, overlayAspect, fitMode)
                                        }
                                    }
                                },
                                update = { tv ->
                                    // 注意：不要在此重复 setVideoTextureView —— 40ms 重绘会反复重连解码器 Surface 导致黑屏；
                                    // 只在 factory 绑定一次，并在宽高 / 画幅 / 处理方式变化时更新 TextureView 变换矩阵。
                                    applySupplementTextureTransform(tv, overlayAspect, fitMode)
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable { latestSurfaceTap.value() }
                            )
                        }
                    }
                    // 补充画面自己的脱敏框（手动 / 模板 / 自动按敏感信息总开关过滤）＋ 补充片自己的路人脸；
                    // 主片脱敏框与主片路人圈在当前区间隐藏，绝不套到补充画面上。
                    val suppRegions = SensitiveRedactionRules.regionsForRender(
                        r.supplementRedactionRegions,
                        autoSensitiveEnabled = sensitiveRedactionEnabled
                    )
                    val suppAspect = suppVideoAspect[r.associationId] ?: (16f / 9f)
                    val suppCropToFill = fitMode == PictureFitMode.CROP
                    val suppFaces = if (blurPasserbyFaces) suppFaceCache[r.associationId].orEmpty() else emptyList()
                    if (suppRegions.isNotEmpty() || suppFaces.isNotEmpty()) {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val suppLayout = ManualRedactionCodec.layoutFor(
                                suppAspect, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), suppCropToFill
                            )
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val suppActive = ManualRedactionCodec.activeAt(suppRegions, activeReplacementSourceMs)
                                suppActive.forEach { region -> drawRedactionRect(region, suppLayout) }
                                val suppLocalMs = (activeReplacementSourceMs - r.effectiveSourceStartMs).coerceAtLeast(0L)
                                suppFaces.filter { abs(it.timestampMs - suppLocalMs) <= 450L }.forEach { f ->
                                    val cx = ManualRedactionCodec.toViewX(suppLayout, f.centerXNorm)
                                    val cy = ManualRedactionCodec.toViewY(suppLayout, f.centerYNorm)
                                    val radius = (f.radiusNorm * size.width * 1.35f).coerceIn(18f, 80f)
                                    drawCircle(color = Color(0xD8CBD5E1), radius = radius, center = Offset(cx, cy))
                                    drawCircle(
                                        color = Color(0xFF64748B),
                                        radius = radius,
                                        center = Offset(cx, cy),
                                        style = Stroke(width = 2f)
                                    )
                                }
                            }
                        }
                    }
                }

                // 实时 LUT 色调预演 + 亮度调节预览 + 电影暗角预览（原片模式旁路）；主片剪辑亮度 / 暗角 / 转场在换画面区间不套到补充画面
                val tintOverlay = remember(colorLut) { ColorLutEngine.previewTintOverlay(colorLut) }
                if (!originalMode && tintOverlay != Color.Transparent) {
                    Box(modifier = Modifier.fillMaxSize().background(tintOverlay))
                }
                if (!originalMode && activeReplacement == null && abs(dc.brightness) > 0.01f) {
                    val bColor = if (dc.brightness > 0f) Color.White else Color.Black
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(bColor.copy(alpha = (abs(dc.brightness) * 0.65f).coerceIn(0f, 0.35f)))
                    )
                }
                if (!originalMode && activeReplacement == null && dc.vignette > 0.01f) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = dc.vignette.coerceIn(0f, 0.75f))),
                                center = Offset(size.width / 2f, size.height / 2f),
                                radius = (size.maxDimension * 0.68f).coerceAtLeast(10f)
                            )
                        )
                    }
                }

                // 实时转场黑场/闪白叠层（原片模式旁路）
                if (!originalMode && activeReplacement == null && transitionAlphaAndColor.first > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(transitionAlphaAndColor.second.copy(alpha = transitionAlphaAndColor.first))
                    )
                }

                // 实时路人脱敏预览 + 点击人脸框一键标为同伴豁免（原片模式旁路隐私打码）
                val activeClipId = dc.id
                val detectedFaces = faceCache[activeClipId].orEmpty()
                if (!originalMode && activeReplacement == null && blurPasserbyFaces && detectedFaces.isNotEmpty()) {
                    val visibleFaces = remember(detectedFaces, playbackPosMs) {
                        val grouped = detectedFaces.filter { abs(it.timestampMs - playbackPosMs) <= 450L }
                        grouped.ifEmpty { detectedFaces.take(4) }
                    }
                    if (visibleFaces.isNotEmpty()) {
                        val faceTapInteractive = onToggleFaceExempt != null || videoSurfaceTapTogglesPlayback
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .let { mod ->
                                    // 对比小窗等非交互预览：只显示打码区域，不拦截点击、不绕过外部统一播放控制
                                    if (faceTapInteractive) {
                                        mod.pointerInput(activeClipId, visibleFaces, videoSurfaceTapTogglesPlayback) {
                                            detectTapGestures { offset ->
                                                val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                                val ny = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                                val hit = visibleFaces.minByOrNull { hypot(it.centerXNorm - nx, it.centerYNorm - ny) }
                                                if (hit != null && hypot(hit.centerXNorm - nx, hit.centerYNorm - ny) <= (hit.radiusNorm * 1.8f).coerceAtLeast(0.12f)) {
                                                    onToggleFaceExempt?.invoke(activeClipId, hit.centerXNorm, hit.centerYNorm)
                                                } else if (videoSurfaceTapTogglesPlayback) {
                                                    latestSurfaceTap.value()
                                                }
                                            }
                                        }
                                    } else {
                                        mod
                                    }
                                }
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                visibleFaces.forEach { f ->
                                    val cx = f.centerXNorm * size.width
                                    val cy = f.centerYNorm * size.height
                                    val r = (f.radiusNorm * size.width * 1.35f).coerceIn(18f, 80f)
                                    if (f.isPasserby) {
                                        drawCircle(
                                            color = Color(0xD8CBD5E1),
                                            radius = r,
                                            center = Offset(cx, cy)
                                        )
                                        drawCircle(
                                            color = Color(0xFF64748B),
                                            radius = r,
                                            center = Offset(cx, cy),
                                            style = Stroke(width = 2f)
                                        )
                                    } else {
                                        drawCircle(
                                            color = Color(0xAA10B981),
                                            radius = r,
                                            center = Offset(cx, cy),
                                            style = Stroke(width = 2.5f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 手动脱敏框实时预览：生效框始终遮盖显示；编辑模式下显示全部框轮廓、拖拽绘制新框、点选删除
                // （原片模式旁路手动脱敏叠层与编辑手势）
                val manualClipId = dc.id
                val manualRegions = manualRedactionsByClip[manualClipId].orEmpty()
                val manualActive = remember(manualRegions, clipTimeMs) {
                    ManualRedactionCodec.activeAt(manualRegions, clipTimeMs)
                }
                val manualAspect = videoAspectById[manualClipId] ?: (16f / 9f)
                val manualCropToFill = aspectRatio != ExportAspectRatio.ORIGINAL
                val redactDragColor = CueColors.AccentBlue
                val autoRedactTagColor = Color(0xE6B45309)
                val templateRedactTagColor = Color(0xE61D4ED8)
                if (!originalMode && activeReplacement == null && (manualRegions.isNotEmpty() || redactionEditMode)) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            // 与播放器相同的旋转 / 镜像 / 缩放 / 运镜变换，使脱敏框预览与导出一致（导出时叠层置于画面变换之前）
                            .let { mod ->
                                if (needsTransform) {
                                    mod.graphicsLayer {
                                        rotationZ = dc.rotationDeg.toFloat()
                                        scaleX = effScaleX
                                        scaleY = effScale
                                        translationX = kbShiftX
                                    }
                                } else {
                                    mod
                                }
                            }
                            .let { mod ->
                                if (redactionEditMode && onAddManualRedactionRegion != null) {
                                    mod
                                        .pointerInput(manualClipId, manualRegions, manualAspect, manualCropToFill, templateCategory, redactionEffect, redactionRange) {
                                            detectTapGestures { offset ->
                                                val layout = ManualRedactionCodec.layoutFor(
                                                    manualAspect, size.width.toFloat(), size.height.toFloat(), manualCropToFill
                                                )
                                                val xNorm = ManualRedactionCodec.toNormX(layout, offset.x)
                                                val yNorm = ManualRedactionCodec.toNormY(layout, offset.y)
                                                val hit = ManualRedactionCodec.hitTestAny(manualRegions, xNorm, yNorm)
                                                if (hit != null) {
                                                    // 点已有框（手动 / 模板 / 自动敏感框）：删除
                                                    onRemoveManualRedactionRegion?.invoke(manualClipId, hit.id)
                                                } else if (templateCategory != null) {
                                                    // 已点选敏感类别模板且点按空白处：按真实像素宽高比在点按位置居中放置模板框
                                                    val template = SensitiveRedactionRules.templateRegion(
                                                        category = templateCategory,
                                                        frameAspect = manualAspect,
                                                        centerXNorm = xNorm,
                                                        centerYNorm = yNorm,
                                                        effect = redactionEffect,
                                                        startMs = redactionRange.first,
                                                        endMs = redactionRange.second
                                                    )
                                                    onAddManualRedactionRegion.invoke(manualClipId, template)
                                                    onTemplatePlaced?.invoke()
                                                }
                                            }
                                        }
                                        .pointerInput(manualClipId, manualRegions, manualAspect, manualCropToFill, redactionEffect, redactionRange) {
                                            detectDragGestures(
                                                onDragStart = { off ->
                                                    redactDragStart = off
                                                    redactDragCurrent = off
                                                },
                                                onDrag = { change, _ ->
                                                    redactDragCurrent = change.position
                                                    change.consume()
                                                },
                                                onDragEnd = {
                                                    val start = redactDragStart
                                                    val end = redactDragCurrent
                                                    redactDragStart = null
                                                    redactDragCurrent = null
                                                    if (start != null && end != null) {
                                                        val layout = ManualRedactionCodec.layoutFor(
                                                            manualAspect, size.width.toFloat(), size.height.toFloat(), manualCropToFill
                                                        )
                                                        val region = ManualRedactionCodec.rectFromDrag(
                                                            startX = start.x, startY = start.y,
                                                            endX = end.x, endY = end.y,
                                                            layout = layout,
                                                            effect = redactionEffect,
                                                            startMs = redactionRange.first,
                                                            endMs = redactionRange.second
                                                        )
                                                        if (region != null) onAddManualRedactionRegion.invoke(manualClipId, region)
                                                    }
                                                },
                                                onDragCancel = {
                                                    redactDragStart = null
                                                    redactDragCurrent = null
                                                }
                                            )
                                        }
                                } else {
                                    mod
                                }
                            }
                    ) {
                        val layout = ManualRedactionCodec.layoutFor(
                            manualAspect, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), manualCropToFill
                        )
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val inactive = if (redactionEditMode) manualRegions.filter { it !in manualActive } else emptyList()
                            inactive.forEach { region ->
                                val r = ManualRedactionCodec.regionViewRect(layout, region)
                                drawRect(
                                    color = Color.White.copy(alpha = 0.85f),
                                    topLeft = Offset(r[0], r[1]),
                                    size = androidx.compose.ui.geometry.Size(r[2] - r[0], r[3] - r[1]),
                                    style = Stroke(
                                        width = 2f,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                                    )
                                )
                            }
                            manualActive.forEach { region -> drawRedactionRect(region, layout) }
                            // 编辑模式下为生效中的自动敏感框 / 模板框绘制来源标签，便于人工核对类别与来源
                            if (redactionEditMode) {
                                manualActive.forEach { region ->
                                    val label = when {
                                        region.isAutoSensitive -> "${region.originLabel()} · 点按删除"
                                        region.source == RedactionSource.TEMPLATE -> "${region.originLabel()} · 点按删除"
                                        else -> null
                                    }
                                    if (label != null) {
                                        val r = ManualRedactionCodec.regionViewRect(layout, region)
                                        if (r[2] - r[0] >= 24f && r[3] - r[1] >= 16f) {
                                            drawRedactionTag(
                                                text = label,
                                                x = r[0],
                                                y = r[1],
                                                backgroundColor = if (region.isAutoSensitive) autoRedactTagColor else templateRedactTagColor
                                            )
                                        }
                                    }
                                }
                            }
                            val start = redactDragStart
                            val current = redactDragCurrent
                            if (start != null && current != null) {
                                val left = minOf(start.x, current.x)
                                val top = minOf(start.y, current.y)
                                val dragSize = androidx.compose.ui.geometry.Size(
                                    kotlin.math.abs(current.x - start.x),
                                    kotlin.math.abs(current.y - start.y)
                                )
                                drawRect(
                                    color = redactDragColor.copy(alpha = 0.22f),
                                    topLeft = Offset(left, top),
                                    size = dragSize
                                )
                                drawRect(
                                    color = redactDragColor,
                                    topLeft = Offset(left, top),
                                    size = dragSize,
                                    style = Stroke(width = 2.5f)
                                )
                            }
                        }
                        if (redactionEditMode) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(start = 8.dp, bottom = 8.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(CueColors.HudSurface)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                val clipOrdinal = validPlaylist.indexOfFirst { it.id == manualClipId }.let { if (it < 0) 1 else it + 1 }
                                Text(
                                    text = if (templateCategory != null) {
                                        "点按画面放置「${templateCategory.shortLabel}」模板框（宽高比≈${templateCategory.templateAspect}:1）· 点已有框删除 · 片段 #$clipOrdinal"
                                    } else {
                                        "拖拽绘制脱敏框 · 点已有框删除 · 作用于片段 #$clipOrdinal"
                                    },
                                    fontSize = CueTypography.tagSize,
                                    lineHeight = CueTypography.tagLine,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (templateCategory != null) CueColors.AccentBlue else CueColors.AccentViolet
                                )
                            }
                        }
                    }
                }

                // 中上方矢量动效卡实时预览（原片模式不绘制动效贴纸）
                if (!originalMode) {
                AnimatedVisibility(
                    visible = activeMotion != null,
                    enter = fadeIn() + scaleIn(initialScale = 0.88f),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 40.dp)
                ) {
                    activeMotion?.let { m ->
                        val defaultAccent = CueColors.AccentBlue
                        val accent = remember(m.accentHex, defaultAccent) {
                            runCatching { Color(android.graphics.Color.parseColor(m.accentHex)) }
                                .getOrDefault(defaultAccent)
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(CueColors.HudSurface)
                                .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(14.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(accent)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = MotionType.fromNameSafe(m.motionType).displayName,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                            Spacer(modifier = Modifier.width(7.dp))
                            Column {
                                Text(
                                    text = m.title,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CueColors.InkPrimary
                                )
                                if (m.subtitle.isNotBlank()) {
                                    Text(
                                        text = m.subtitle,
                                        fontSize = 9.sp,
                                        color = CueColors.InkSecondary
                                    )
                                }
                            }
                        }
                    }
                }
                }

                // 底部双语字幕实时预览（跟随 SubtitleStylePreset 风格实时变化；原片模式旁路字幕）
                if (!originalMode) {
                if (zhSub.isNotEmpty() || enSub.isNotEmpty()) {
                    val (subBg, subZhColor, subEnColor) = when (subtitleStyle) {
                        SubtitleStylePreset.CLASSIC_DARK -> Triple(Color(0xD9111318), Color.White, Color(0xFFD6DCE8))
                        SubtitleStylePreset.CINEMA_YELLOW -> Triple(Color(0xB80C0E12), Color(0xFFFBBF24), Color(0xFFF8FAFC))
                        SubtitleStylePreset.MINIMAL_WHITE -> Triple(Color(0xE8FFFFFF), Color(0xFF111827), Color(0xFF4B5563))
                        SubtitleStylePreset.VARIETY_STROKE -> Triple(Color(0xCC2563EB), Color.White, Color(0xFFE0F2FE))
                    }
                    // P04：监视器内字幕按预览高度/字号收敛行数，避免长双语字幕压住顶部标识与换画面提示
                    val captionLines = if (bottomTransport) {
                        PreviewMonitorLayout.captionMaxLines(
                            previewHeightDp = monitorHeightDp.value.toInt(),
                            fontScale = fontScale,
                            hasReplacementPill = activeReplacement != null,
                            redactionEditMode = redactionEditMode
                        )
                    } else {
                        2
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = 12.dp, end = 12.dp, bottom = if (bottomTransport) 50.dp else 8.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(subBg)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (clipCues.size > 1 && activeCueIndex >= 0 && !bottomTransport) {
                            Text(
                                text = "${activeCueIndex + 1}/${clipCues.size}",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (subtitleStyle == SubtitleStylePreset.MINIMAL_WHITE) CueColors.AccentBlue else Color(0xFF93C5FD)
                            )
                        }
                        if (zhSub.isNotEmpty()) {
                            Text(
                                text = zhSub,
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = subZhColor,
                                textAlign = TextAlign.Center,
                                maxLines = captionLines,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (enSub.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(1.dp))
                            Text(
                                text = enSub,
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                                color = subEnColor,
                                textAlign = TextAlign.Center,
                                maxLines = captionLines,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                }
            }

            // 任务卡 07：换画面生效提示 + 一键返回原画面（移除该换画面关联，可撤销恢复）
            if (activeReplacement != null) {
                val r = activeReplacement
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(
                            top = if (bottomTransport) {
                                PreviewMonitorLayout.replacementPillTopDp(fontScale).dp
                            } else {
                                58.dp
                            }
                        )
                        .widthIn(max = maxWidth * if (bottomTransport) 0.90f else 0.62f)
                        .clip(RoundedCornerShape(50))
                        .background(CueColors.HudSurface)
                        .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = buildString {
                            when {
                                suppPreviewError != null -> append("补充画面预览异常，请检查素材")
                                renderedSupplement != r.associationId -> append("正在加载补充画面…")
                                else -> append("换画面中 · 主片原声保留")
                            }
                            if (!r.redactionVerified) append(" · 待补脱敏扫描（导出将被拦截）")
                        },
                        modifier = Modifier.weight(1f, fill = false),
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (r.redactionVerified) CueColors.AccentBlue else CueColors.AccentCoralInk
                    )
                    if (onReturnOriginalForReplacement != null) {
                        Text(
                            text = "返回原画面",
                            fontSize = 9.sp,
                            lineHeight = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.AccentBlue,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(role = Role.Button, onClickLabel = "返回原画面") {
                                    onReturnOriginalForReplacement.invoke(r.association.associationId)
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            // 监视器左上角：单段 / 整片连播切换 + 画幅标注（原片模式下隐藏，仅保留原片标识）
            // P04：剪辑监视器播放中自动收起（点击画面唤回），为非必要控制让出画面与字幕空间。
            if (!originalMode && showSequenceToggle && validPlaylist.isNotEmpty() && infoChromeVisible) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(50))
                        .background(CueColors.HudSurface)
                        .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(50))
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ModeTabBadge(
                        text = "单段",
                        selected = !fullSequenceMode,
                        onClick = { fullSequenceMode = false }
                    )
                    ModeTabBadge(
                        text = "整片 ${NleTimelineFormat.formatSeconds(totalSequenceMs)}",
                        selected = fullSequenceMode,
                        onClick = { fullSequenceMode = true }
                    )
                }
            }

            // 监视器右上角：LUT / BGM / 脱敏 / AI 标识 / 暂停按钮（原片模式隐藏全部成片标识）
            if (!originalMode) {
            FlowRow(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    // 右侧标识按播放器宽度折行（最多约占 56% 宽度），避免画幅 / LUT / 脱敏 / 人脸豁免 / 序号过多时
                    // 向左溢出盖住「单段 / 整片」切换（QA 回归）。
                    .widthIn(max = maxWidth * 0.56f)
                    // 320dp 窄屏：让出左侧「单段 / 整片」切换所需的横向空间，避免右侧标识向左盖住时长
                    .then(if (maxWidth < 360.dp) Modifier.widthIn(max = maxWidth * 0.40f) else Modifier),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (infoChromeVisible && !compactReplacementPreview && aspectRatio != ExportAspectRatio.ORIGINAL) {
                    HudChip(text = aspectRatio.displayName, color = CueColors.InkPrimary, modifier = Modifier.align(Alignment.CenterVertically))
                }
                if (infoChromeVisible && colorLut != ColorLutPreset.ORIGINAL) {
                    HudChip(text = colorLut.displayName, color = CueColors.AccentBlue, modifier = Modifier.align(Alignment.CenterVertically))
                }
                if (infoChromeVisible && blurPasserbyFaces) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(RoundedCornerShape(50))
                            .background(CueColors.HudSurface)
                            .padding(horizontal = 7.dp, vertical = 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.FaceRetouchingOff,
                                contentDescription = null,
                                tint = CueColors.AccentEmerald,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("点人脸豁免", fontSize = 9.sp, color = CueColors.AccentEmerald, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                val manualRegionCount = if (compactReplacementPreview) 0 else manualRedactionsByClip[dc.id]?.size ?: 0
                if (manualRegionCount > 0) {
                    // 隐私状态永不随自动收起隐藏；窄屏 / 大字号用紧凑单行文案，避免折行压住字幕
                    val autoSensitiveCount = manualRedactionsByClip[dc.id]?.count { it.isAutoSensitive } ?: 0
                    val compactPrivacy = fontScale > 1.05f || monitorWidthDp < 300.dp
                    HudChip(
                        text = PreviewMonitorLayout.privacyChipLabel(manualRegionCount, autoSensitiveCount, compactPrivacy),
                        color = CueColors.AccentViolet,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                }
                // 诚实标注：端侧规则 DSP（高通 + 噪音底估计 + 平滑门限），不宣称 AI 模型
                if (infoChromeVisible && voiceEnhanceDspEnabled && VoiceEnhancePolicy.clipHasSpeech(dc)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(RoundedCornerShape(50))
                            .background(CueColors.HudSurface)
                            .padding(horizontal = 7.dp, vertical = 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.GraphicEq,
                                contentDescription = null,
                                tint = CueColors.AccentEmerald,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = VoiceEnhanceDsp.DISPLAY_NAME,
                                fontSize = 9.sp,
                                color = CueColors.AccentEmerald,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                // 序号 chip 仅在非剪辑监视器（小窗）显示：监视器内已由时间线与片段高亮表达，且多一枚 chip 会折行压住字幕
                if (!bottomTransport && infoChromeVisible && effectiveSequenceMode && !compactReplacementPreview) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(RoundedCornerShape(50))
                            .background(CueColors.HudSurface)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (bgmTrack != BgmTrack.NONE || customBgmPath.isNotBlank()) {
                                Icon(
                                    Icons.Outlined.MusicNote,
                                    contentDescription = null,
                                    tint = CueColors.AccentBlue,
                                    modifier = Modifier.size(11.dp)
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                            }
                            Text(
                                text = "${activeIndex + 1}/${validPlaylist.size}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = CueColors.InkPrimary
                            )
                        }
                    }
                }
                if (isPlaying && !bottomTransport) {
                    // 播放 / 暂停为播放器主要控制：触控热区 48dp，内部保持 30dp 视觉圆钮
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .size(48.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = "暂停播放" }
                            .clickable(role = Role.Button, onClickLabel = "暂停播放") { exoPlayer.pause() },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(CueColors.HudSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Pause,
                                contentDescription = null,
                                tint = CueColors.InkPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
            }

            // AI 声明角标（原片模式旁路）
            if (!originalMode && aiDisclosureEnabled) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0x99111318))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text("CueLens · AI辅助", fontSize = 8.sp, color = Color.White)
                }
            }

            // 原片模式：明确标识当前为未应用效果的原始画面
            if (originalMode) {
                OriginalModeBadge(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp)
                )
            }

            // 按住看原片按钮：按住时保持当前时间位置并显示原片，松开恢复成片预览与播放状态
            if (holdOriginalEnabled) {
                HoldOriginalButton(
                    holdingOriginal = holdingOriginal,
                    extraBottomPadding = if (redactionEditMode && !originalMode) 38.dp else 2.dp,
                    onHoldChange = { holding -> holdingOriginal = holding },
                    modifier = Modifier.align(Alignment.BottomStart)
                )
            }

            if ((!isPlaying || bottomTransport) && !originalMode) {
                val action = if (isPlaying) "暂停播放" else "播放"
                Box(
                    modifier = Modifier
                        .align(if (bottomTransport) Alignment.BottomCenter else Alignment.Center)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(CueColors.HudSurface)
                        .border(1.dp, CueColors.BorderHairline, CircleShape)
                        .semantics { contentDescription = action }
                        .clickable(role = Role.Button, onClickLabel = action) {
                            if (isPlaying) exoPlayer.pause() else exoPlayer.play()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        tint = CueColors.InkPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}

/**
 * 原片模式顶部标识：明确提示当前画面为未应用任何成片效果的原始帧，并列出已旁路的处理项。
 */
@Composable
private fun OriginalModeBadge(modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(CueColors.HudSurface)
                .border(1.dp, CueColors.AccentBlue.copy(alpha = 0.45f), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Visibility,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "原片（未应用效果）",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(CueColors.HudSurface)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Text(
                text = "已旁路调色 / 字幕 / 动效 / 转场 / 隐私打码 · 松开恢复成片",
                fontSize = 9.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

/**
 * 「按住看原片」按钮：按下即进入原片模式，松开（或手势被取消）即恢复成片。
 * 触控热区高度不小于 48dp；按钮在原片模式下保持可见（仅切换为深色激活态），避免因节点移除中断按压手势。
 */
@Composable
private fun HoldOriginalButton(
    holdingOriginal: Boolean,
    extraBottomPadding: Dp,
    onHoldChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestOnHoldChange by rememberUpdatedState(onHoldChange)
    Box(
        modifier = modifier
            .padding(start = 4.dp, bottom = extraBottomPadding)
            .heightIn(min = CueDimens.touchTarget)
            .clip(RoundedCornerShape(50))
            .semantics {
                contentDescription = if (holdingOriginal) "原片中 · 松开恢复" else "按住看原片"
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        latestOnHoldChange(true)
                        try {
                            tryAwaitRelease()
                        } finally {
                            latestOnHoldChange(false)
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (holdingOriginal) CueColors.InkPrimary else CueColors.HudSurface)
                .border(
                    1.dp,
                    if (holdingOriginal) CueColors.InkPrimary else CueColors.BorderHairline,
                    RoundedCornerShape(50)
                )
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.TouchApp,
                contentDescription = null,
                tint = if (holdingOriginal) CueColors.OnInkPrimary else CueColors.AccentBlue,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (holdingOriginal) "原片中 · 松开恢复" else "按住看原片",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (holdingOriginal) CueColors.OnInkPrimary else CueColors.InkPrimary
            )
        }
    }
}

@Composable
private fun HudChip(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(CueColors.HudSurface)
            .padding(horizontal = 7.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = color
        )
    }
}

@Composable
private fun ModeTabBadge(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            // 单段 / 整片模式切换：保证 48dp 触控热区，避免窄屏预览里难以点中
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .background(if (selected) CueColors.InkPrimary else Color.Transparent)
            .semantics {
                this.selected = selected
                contentDescription = if (selected) "当前播放模式：$text" else "切换播放模式：$text"
            }
            .clickable(role = Role.Tab, onClickLabel = "切换为 $text", onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) CueColors.OnInkPrimary else CueColors.InkPrimary,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun playSynthesizedSfx(
    context: android.content.Context,
    sfxType: SfxType,
    holder: androidx.compose.runtime.MutableState<MediaPlayer?>
) {
    runCatching {
        val dir = File(context.cacheDir, "sfx_preview").apply { if (!exists()) mkdirs() }
        val wav = File(dir, "sfx_${sfxType.name.lowercase(Locale.US)}.wav")
        if (!wav.exists() || wav.length() < 44L) {
            val samples = EdgeSoundSynth.synthesizeSamples(sfxType, EdgeSoundSynth.SAMPLE_RATE)
            EdgeSoundSynth.writePcm16MonoWav(wav, samples, EdgeSoundSynth.SAMPLE_RATE)
        }
        holder.value?.let { prev -> runCatching { prev.release() } }
        val mp = MediaPlayer().apply {
            setDataSource(wav.absolutePath)
            setVolume(0.75f, 0.75f)
            setOnCompletionListener { player -> runCatching { player.release() } }
            prepare()
            start()
        }
        holder.value = mp
    }
}

/**
 * 构建预览用 ExoPlayer：音频链挂载端侧基础降噪(DSP) AudioProcessor（关闭时逐字节透传）。
 * 其余音频能力（浮点输出、AudioTrack 播放参数、默认 AudioProcessorChain）与原默认构造保持一致。
 */
@OptIn(UnstableApi::class)
private fun buildPreviewExoPlayer(context: Context, dspProcessor: VoiceEnhanceAudioProcessor): ExoPlayer {
    val renderersFactory = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean
        ): AudioSink {
            return DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(dspProcessor))
                .build()
        }
    }
    return ExoPlayer.Builder(context, renderersFactory).build()
}

private fun buildClippedMediaItem(clip: ClipEntity): MediaItem {
    val builder = MediaItem.Builder().setUri(Uri.fromFile(File(clip.filePath)))
    val safeDur = clip.durationMs.coerceAtLeast(500L)
    val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else safeDur
    val safeStart = clip.trimStartMs.coerceIn(0L, (safeDur - 500L).coerceAtLeast(0L))
    val safeEnd = endMs.coerceIn((safeStart + 500L).coerceAtMost(safeDur), safeDur)
    if (safeStart > 0L || safeEnd < safeDur) {
        builder.setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(safeStart)
                .setEndPositionMs(safeEnd)
                .build()
        )
    }
    return builder.build()
}

/**
 * 任务卡 07：把补充画面的 TextureView 内容按目标画幅做等比适配（FIT 留黑边 / CROP 居中铺满裁切），
 * 与导出端 Presentation(LAYOUT_SCALE_TO_FIT / LAYOUT_SCALE_TO_FIT_WITH_CROP) 同一几何口径，
 * 也保证补充片自身脱敏框（按同一 layout 映射）落在正确的画面位置。
 */
private fun applySupplementTextureTransform(textureView: TextureView, videoAspect: Float, fitMode: PictureFitMode) {
    val w = textureView.width.toFloat()
    val h = textureView.height.toFloat()
    if (w <= 0f || h <= 0f) return
    val va = if (videoAspect.isFinite() && videoAspect > 0.05f) videoAspect else (16f / 9f)
    val ca = w / h
    val fitSx: Float
    val fitSy: Float
    if (va > ca) {
        fitSx = 1f
        fitSy = (w / va) / h
    } else {
        fitSx = (h * va) / w
        fitSy = 1f
    }
    val sx: Float
    val sy: Float
    if (fitMode == PictureFitMode.FIT) {
        sx = fitSx
        sy = fitSy
    } else {
        // CROP：等比放大到铺满，溢出部分居中裁掉
        if (va > ca) {
            sx = (h * va) / w
            sy = 1f
        } else {
            sx = 1f
            sy = (w / va) / h
        }
    }
    val matrix = Matrix().apply { setScale(sx, sy, w / 2f, h / 2f) }
    textureView.setTransform(matrix)
}

/** 读取原片显示画幅（宽/高，已按旋转元数据交换宽高）；失败返回 0f。 */
private fun resolveVideoAspect(filePath: String): Float {
    return runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(filePath)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val (dw, dh) = if (rotation == 90 || rotation == 270) h to w else w to h
            if (dw > 0 && dh > 0) dw.toFloat() / dh.toFloat() else 0f
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrDefault(0f)
}

/** 编辑模式下在自动敏感框 / 模板框左上角绘制来源标签（圆角底 + 白字，优先放在框上方，空间不足时放在框内顶部）。 */
private fun DrawScope.drawRedactionTag(
    text: String,
    x: Float,
    y: Float,
    backgroundColor: Color
) {
    val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 24f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = backgroundColor.toArgb()
        style = android.graphics.Paint.Style.FILL
    }
    val fm = textPaint.fontMetrics
    val textHeight = (fm.descent - fm.ascent).coerceAtLeast(1f)
    val padH = 12f
    val padV = 6f
    val tagWidth = textPaint.measureText(text) + padH * 2f
    val tagHeight = textHeight + padV * 2f
    val left = x.coerceIn(4f, (size.width - tagWidth - 4f).coerceAtLeast(4f))
    val above = y - tagHeight - 2f
    val top = if (above >= 4f) above else (y + 4f).coerceAtMost((size.height - tagHeight - 4f).coerceAtLeast(4f))
    val rect = android.graphics.RectF(left, top, left + tagWidth, top + tagHeight)
    drawContext.canvas.nativeCanvas.drawRoundRect(rect, 10f, 10f, bgPaint)
    drawContext.canvas.nativeCanvas.drawText(text, left + padH, top + padV - fm.ascent, textPaint)
}

/** 预览用脱敏框绘制：马赛克 = 浅底 + 深色棋盘格；模糊 = 磨砂渐变 + 描边（均为遮盖显示，与导出口径一致）。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRedactionRect(
    region: ManualRedactionRegion,
    layout: ManualRedactionCodec.ContentLayout
) {
    val r = ManualRedactionCodec.regionViewRect(layout, region)
    val left = r[0]
    val top = r[1]
    val width = (r[2] - r[0]).coerceAtLeast(0f)
    val height = (r[3] - r[1]).coerceAtLeast(0f)
    if (width < 1f || height < 1f) return
    val topLeft = Offset(left, top)
    val size = androidx.compose.ui.geometry.Size(width, height)
    when (region.effect) {
        RedactionEffect.BLUR -> {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xF2E2E8F0), Color(0xF2F1F5F9), Color(0xF2E2E8F0)),
                    start = topLeft,
                    end = Offset(left + width, top + height)
                ),
                topLeft = topLeft,
                size = size
            )
            drawRect(
                color = Color(0x78475569),
                topLeft = topLeft,
                size = size,
                style = Stroke(width = 1.5f)
            )
        }
        RedactionEffect.MOSAIC -> {
            drawRect(color = Color(0xFFCBD2DE), topLeft = topLeft, size = size)
            val cell = (minOf(width, height) / 4f).coerceAtLeast(10f)
            var y = top
            var row = 0
            while (y < top + height) {
                var x = left
                var col = 0
                while (x < left + width) {
                    if ((row + col) % 2 == 0) {
                        drawRect(
                            color = Color(0xFF606B80),
                            topLeft = Offset(x, y),
                            size = androidx.compose.ui.geometry.Size(
                                minOf(cell, left + width - x),
                                minOf(cell, top + height - y)
                            )
                        )
                    }
                    x += cell
                    col++
                }
                y += cell
                row++
            }
        }
    }
}
