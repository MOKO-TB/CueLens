package com.cuelens.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CropRotate
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MovieFilter
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.audio.AudioBeatDetector
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.CreativeFrameStyle
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.KenBurnsMode
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.SfxType
import com.cuelens.app.model.ShotType
import com.cuelens.app.highlight.TimelineSoundHighlight
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.ui.theme.CueColors
import java.util.Locale
import kotlin.math.roundToInt

private enum class NleInspectorTool {
    NONE, TRIM, SPEED, VOLUME, TRANSITION, ADD_EFFECT, COLOR, TRANSFORM, KEN_BURNS
}

data class NleTimelineState(
    val clips: List<ClipEntity>,
    val selectedClipId: Long?,
    val subtitleCues: List<SubtitleCueEntity>,
    val motionOverlays: List<MotionOverlayEntity>,
    val sfxEvents: List<SfxEventEntity>,
    val bgmTrack: BgmTrack,
    val customBgmName: String,
    val customBgmBpm: Int,
    val customBgmBeatsJson: String,
    val aspectRatio: ExportAspectRatio,
    val globalPosMs: Long,
    val totalDurationMs: Long,
    val activeClipId: Long?,
    val clipLocalSourceMs: Long,
    val isPlaying: Boolean,
    val canUndo: Boolean,
    val isExpandedLayout: Boolean = false,
    /** 自动章节（成片全局时间），非空时在标尺下方显示章节轨并可点击跳转。 */
    val chapters: List<StoryChapter> = emptyList(),
    /** 端侧声音高光打点（成片全局时间，已按总开关过滤）；非空时在章节轨下方显示「声音高光轨」并可点击跳转。 */
    val soundHighlights: List<TimelineSoundHighlight> = emptyList()
)

class NleTimelineActions(
    val onTogglePlayPause: () -> Unit,
    val onSeekGlobalMs: (Long) -> Unit,
    val onSelectClip: (Long) -> Unit,
    val onUndo: () -> Unit,
    val onSplitClipAt: (clipId: Long, splitSourceMs: Long) -> Unit,
    val onUpdateTrim: (clipId: Long, startMs: Long, endMs: Long) -> Unit,
    val onUpdateSpeed: (clipId: Long, speed: Float) -> Unit,
    val onUpdateVolume: (clipId: Long, volumeGain: Float) -> Unit,
    val onUpdateTransition: (clipId: Long, transition: ClipTransition) -> Unit,
    val onChangeAspectRatio: (ExportAspectRatio) -> Unit,
    val onMoveOrder: (clipId: Long, delta: Int) -> Unit,
    val onToggleInclude: (clipId: Long, included: Boolean) -> Unit,
    val onDeleteClip: (clipId: Long) -> Unit,
    val onEditSubtitle: (ClipEntity) -> Unit,
    val onOpenWordTranscript: (ClipEntity) -> Unit,
    val onAddMotionOverlay: (clipId: Long, type: MotionType, title: String) -> Unit,
    val onAddSfxEvent: (clipId: Long, sfxType: SfxType, atOffsetMs: Long) -> Unit,
    val onCreateStylizedCard: (clip: ClipEntity, timeMs: Long, style: CreativeFrameStyle) -> Unit = { _, _, _ -> },
    val onDeleteMotionOverlay: (Long) -> Unit,
    val onDeleteSfxEvent: (Long) -> Unit,
    val onToggleUserLock: (clipId: Long, locked: Boolean) -> Unit = { _, _ -> },
    val onUpdateColorAdjust: (clipId: Long, brightness: Float, contrast: Float, saturation: Float, vignette: Float) -> Unit = { _, _, _, _, _ -> },
    val onUpdateTransform: (clipId: Long, rotationDeg: Int, mirrorH: Boolean, scaleZoom: Float) -> Unit = { _, _, _, _ -> },
    val onUpdateKenBurns: (clipId: Long, mode: KenBurnsMode) -> Unit = { _, _ -> },
    val onUpdateAudioFades: (clipId: Long, fadeInMs: Long, fadeOutMs: Long) -> Unit = { _, _, _ -> },
    val onDuplicateClip: (clipId: Long) -> Unit = {},
    val onFreezeFrameAt: (clip: ClipEntity, timeMs: Long) -> Unit = { _, _ -> },
    val onAutoBeatSnap: () -> Unit = {},
    val onResetClipEdits: (clipId: Long) -> Unit = {}
)

/**
 * 剪映风格多轨非线性编辑器（NLE）：
 * 播放头联动、缩放/拖拽游标、点按分割（Split）、4 轨同步视图（主视频轨多帧胶片条+转场角标 / 字幕轨 / 音频波形+节拍点 / 动效贴纸轨）
 * 及底部上下文剪辑工具栏；播放时时间线自动横向跟随播放头，当前播放片段在字幕 / 音频 / 动效轨高亮。
 */
@Composable
fun NleTimelineEditor(
    state: NleTimelineState,
    actions: NleTimelineActions
) {
    val clips = state.clips
    val selectedClipId = state.selectedClipId
    val subtitleCues = state.subtitleCues
    val motionOverlays = state.motionOverlays
    val sfxEvents = state.sfxEvents
    val bgmTrack = state.bgmTrack
    val customBgmName = state.customBgmName
    val customBgmBpm = state.customBgmBpm
    val customBgmBeatsJson = state.customBgmBeatsJson
    val aspectRatio = state.aspectRatio
    val globalPosMs = state.globalPosMs
    val totalDurationMs = state.totalDurationMs
    val activeClipId = state.activeClipId
    val clipLocalSourceMs = state.clipLocalSourceMs
    val isPlaying = state.isPlaying
    val canUndo = state.canUndo
    val isExpandedLayout = state.isExpandedLayout

    val onTogglePlayPause = actions.onTogglePlayPause
    val onSeekGlobalMs = actions.onSeekGlobalMs
    val onSelectClip = actions.onSelectClip
    val onUndo = actions.onUndo
    val onSplitClipAt = actions.onSplitClipAt
    val onUpdateTrim = actions.onUpdateTrim
    val onUpdateSpeed = actions.onUpdateSpeed
    val onUpdateVolume = actions.onUpdateVolume
    val onUpdateTransition = actions.onUpdateTransition
    val onChangeAspectRatio = actions.onChangeAspectRatio
    val onMoveOrder = actions.onMoveOrder
    val onToggleInclude = actions.onToggleInclude
    val onDeleteClip = actions.onDeleteClip
    val onEditSubtitle = actions.onEditSubtitle
    val onOpenWordTranscript = actions.onOpenWordTranscript
    val onAddMotionOverlay = actions.onAddMotionOverlay
    val onAddSfxEvent = actions.onAddSfxEvent
    val onCreateStylizedCard = actions.onCreateStylizedCard
    val onDeleteMotionOverlay = actions.onDeleteMotionOverlay
    val onDeleteSfxEvent = actions.onDeleteSfxEvent
    val onToggleUserLock = actions.onToggleUserLock
    val onUpdateColorAdjust = actions.onUpdateColorAdjust
    val onUpdateTransform = actions.onUpdateTransform
    val onUpdateKenBurns = actions.onUpdateKenBurns
    val onUpdateAudioFades = actions.onUpdateAudioFades
    val onDuplicateClip = actions.onDuplicateClip
    val onFreezeFrameAt = actions.onFreezeFrameAt
    val onAutoBeatSnap = actions.onAutoBeatSnap
    val onResetClipEdits = actions.onResetClipEdits

    val includedClips = remember(clips) {
        clips.filter { it.includeInEdit }.sortedBy { it.timelineOrder }
    }
    val segments = remember(includedClips) { buildTimelineSegmentWindows(includedClips) }
    val safeTotalMs = (segments.lastOrNull()?.globalEndMs ?: totalDurationMs).coerceAtLeast(1000L)

    val selectedClip = remember(clips, selectedClipId, activeClipId, includedClips) {
        clips.firstOrNull { it.id == selectedClipId }
            ?: clips.firstOrNull { it.id == activeClipId }
            ?: includedClips.firstOrNull()
            ?: clips.firstOrNull()
    }
    var activeTool by remember { mutableStateOf(NleInspectorTool.NONE) }
    var timelineScale by remember(isExpandedLayout) { mutableFloatStateOf(if (isExpandedLayout) 1.35f else 1.0f) }
    val density = LocalDensity.current
    val pxPerSec = (52f * timelineScale).dp
    val videoTrackH = if (isExpandedLayout) 64.dp else 48.dp
    val subtitleTrackH = if (isExpandedLayout) 26.dp else 22.dp
    val audioTrackH = if (isExpandedLayout) 34.dp else 28.dp
    val motionTrackH = if (isExpandedLayout) 24.dp else 20.dp
    val chapterTrackH = if (isExpandedLayout) 20.dp else 18.dp
    val hasChapters = state.chapters.isNotEmpty()
    val soundTrackH = if (isExpandedLayout) 22.dp else 20.dp
    // 声音高光轨：仅显示开关开启且落在片段裁剪窗口内、成片时长内的事件
    val visibleSoundMarkers = remember(state.soundHighlights, safeTotalMs) {
        state.soundHighlights
            .filter { it.withinTrim && it.globalStartMs < safeTotalMs && it.globalEndMs > 0L }
            .sortedBy { it.globalStartMs }
    }
    val hasSoundTrack = visibleSoundMarkers.isNotEmpty()
    val playheadHeight = (if (isExpandedLayout) 174.dp else 148.dp) +
        (if (hasChapters) chapterTrackH + 5.dp else 0.dp) +
        (if (hasSoundTrack) soundTrackH + 5.dp else 0.dp)
    // 章节轨：仅显示落在成片时长内的章节；当前播放位置所在章节高亮
    val visibleChapters = remember(state.chapters, safeTotalMs) {
        state.chapters.filter { it.startMs < safeTotalMs && it.endMs > 0L }
    }
    val activeChapterIndex = remember(visibleChapters, globalPosMs) {
        visibleChapters.indexOfLast { globalPosMs >= it.startMs }.let { if (it < 0 && visibleChapters.isNotEmpty()) 0 else it }
    }
    // 胶片条目标帧宽：手机 48dp / 平板 56dp，随片段宽度与时间轴缩放自适应取帧数
    val filmstripFrameWidthDp = if (isExpandedLayout) 56.dp else 48.dp
    val followWindow = remember { TimelineFollowLogic.FollowWindow() }

    // 播放头位置以 State 暴露给跟随逻辑，避免为每一次 40ms 进度回调整段重启副作用
    val playheadMsState = remember { mutableLongStateOf(globalPosMs) }
    SideEffect { playheadMsState.longValue = globalPosMs }
    // 当前播放位置所在片段序号（用于字幕 / 音频 / 动效轨的“正在播放”高亮）
    val activeSegIndex = remember(segments, globalPosMs) {
        segments.indexOfFirst { globalPosMs < it.globalEndMs }.let { idx ->
            if (idx < 0 && segments.isNotEmpty() && globalPosMs >= segments.last().globalEndMs) {
                segments.lastIndex
            } else {
                idx
            }
        }
    }

    val selectedSeg = remember(segments, selectedClip?.id) {
        segments.firstOrNull { it.clip.id == selectedClip?.id }
    }
    val canSplitSelected = remember(selectedClip, clipLocalSourceMs, selectedSeg) {
        if (selectedClip == null || selectedSeg == null) return@remember false
        val span = selectedSeg.sourceEndMs - selectedSeg.sourceStartMs
        span >= 1200L
    }

    StudioCard(cornerRadius = 20.dp, contentPadding = 12.dp) {
        // 1. 顶部走带与快速工具条（播放/暂停 · 时间码 · 分割 · 撤销 · 画幅比例）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(CueColors.InkPrimary)
                        .clickable { onTogglePlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        tint = CueColors.OnInkPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = "${formatTimecode(globalPosMs)} / ${formatTimecode(safeTotalMs)}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // 时间轴缩放 - / +
                StudioPill(
                    onClick = { timelineScale = (timelineScale - 0.25f).coerceIn(0.6f, 2.4f) },
                    containerColor = CueColors.SurfaceMuted,
                    horizontalPadding = 7.dp,
                    verticalPadding = 3.dp,
                    cornerRadius = 8.dp
                ) {
                    Text("-", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
                }
                StudioPill(
                    onClick = { timelineScale = (timelineScale + 0.25f).coerceIn(0.6f, 2.4f) },
                    containerColor = CueColors.SurfaceMuted,
                    horizontalPadding = 7.dp,
                    verticalPadding = 3.dp,
                    cornerRadius = 8.dp
                ) {
                    Text("+", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
                }

                // 画幅比例切换胶囊
                val nextAspect = remember(aspectRatio) {
                    val all = ExportAspectRatio.entries
                    all[(all.indexOf(aspectRatio) + 1) % all.size]
                }
                StudioPill(
                    onClick = { onChangeAspectRatio(nextAspect) },
                    containerColor = CueColors.AccentBlueSoft,
                    horizontalPadding = 8.dp,
                    verticalPadding = 4.dp,
                    cornerRadius = 8.dp
                ) {
                    Text(
                        text = aspectRatio.displayName,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.AccentBlue,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                // 在当前播放头处分割片段
                StudioPill(
                    onClick = {
                        val target = selectedClip ?: return@StudioPill
                        val seg = selectedSeg ?: return@StudioPill
                        val splitAt = if (activeClipId == target.id &&
                            clipLocalSourceMs in (seg.sourceStartMs + 500L)..(seg.sourceEndMs - 500L)
                        ) {
                            clipLocalSourceMs
                        } else {
                            (seg.sourceStartMs + seg.sourceEndMs) / 2L
                        }
                        onSplitClipAt(target.id, splitAt)
                    },
                    containerColor = if (canSplitSelected) CueColors.SurfaceMuted else CueColors.SurfaceSubtle,
                    horizontalPadding = 8.dp,
                    verticalPadding = 4.dp,
                    cornerRadius = 8.dp
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.ContentCut,
                            contentDescription = "分割",
                            tint = if (canSplitSelected) CueColors.InkPrimary else CueColors.InkMuted,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "分割",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (canSplitSelected) CueColors.InkPrimary else CueColors.InkMuted,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                // 一键按 BGM 节拍卡点对齐
                StudioPill(
                    onClick = onAutoBeatSnap,
                    containerColor = CueColors.TintMintSoft,
                    horizontalPadding = 8.dp,
                    verticalPadding = 4.dp,
                    cornerRadius = 8.dp
                ) {
                    Text(
                        text = "自动卡点",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.AccentEmerald,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                if (canUndo) {
                    IconButton(onClick = onUndo, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Undo,
                            contentDescription = "撤销",
                            tint = CueColors.AccentCoral,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (segments.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(CueColors.SurfaceMuted),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "暂无启用的时间线片段，请在下方勾选素材",
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary
                )
            }
        } else {
            // 2. 多轨可横向滚动时间轴画布（含标尺、主视频轨、字幕轨、音频波形+鼓点轨、动效轨 + 居中/拖拽播放头）
            val hScroll = rememberScrollState()
            val isUserDragging by hScroll.interactionSource.collectIsDraggedAsState()
            var isRulerDragging by remember { mutableStateOf(false) }
            var isProgrammaticScroll by remember { mutableStateOf(false) }
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val minWidthDp = maxWidth
                val computedWidthDp = maxOf(minWidthDp, pxPerSec * (safeTotalMs / 1000f))
                val totalWidthPx = with(density) { computedWidthDp.toPx() }.coerceAtLeast(1f)
                val totalWidthInt = totalWidthPx.roundToInt().coerceAtLeast(1)
                val viewportWidthPx = with(density) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
                val followEdgeMarginPx = with(density) { 6.dp.roundToPx() }

                // 播放联动跟随：播放头越出跟随窗口（播放中）或跑出可视区（暂停 / 跳转）时，动画滚动到锚点；
                // 用户拖动时间线或标尺、惯性滑动期间暂停跟随，松开或再次播放后自动恢复。
                LaunchedEffect(
                    hScroll, totalWidthInt, viewportWidthPx, safeTotalMs,
                    isUserDragging, isRulerDragging, isPlaying
                ) {
                    val mode = TimelineFollowLogic.modeFor(isPlaying)
                    snapshotFlow { playheadMsState.longValue }.collect { posMs ->
                        if (!TimelineFollowLogic.shouldApplyFollow(
                                isUserDragging, isRulerDragging, hScroll.isScrollInProgress, isProgrammaticScroll)
                        ) {
                            return@collect
                        }
                        val playheadX = TimelineFollowLogic.playheadX(posMs, safeTotalMs, totalWidthPx)
                        val target = TimelineFollowLogic.computeFollowScrollTarget(
                            playheadX = playheadX,
                            scrollX = hScroll.value,
                            viewportWidth = viewportWidthPx,
                            contentWidth = totalWidthInt,
                            mode = mode,
                            window = followWindow,
                            edgeMarginPx = followEdgeMarginPx
                        ) ?: return@collect
                        isProgrammaticScroll = true
                        try {
                            hScroll.animateScrollTo(target)
                        } finally {
                            isProgrammaticScroll = false
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(hScroll)
                ) {
                    Box(
                        modifier = Modifier
                            .width(computedWidthDp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(CueColors.SurfaceSubtle)
                            .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(14.dp))
                            .padding(vertical = 8.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            // A. 可点击/拖拽的刻度标尺
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(20.dp)
                                    .pointerInput(safeTotalMs, totalWidthPx) {
                                        detectTapGestures { pos ->
                                            val targetMs = ((pos.x / totalWidthPx).coerceIn(0f, 1f) * safeTotalMs).toLong()
                                            onSeekGlobalMs(targetMs)
                                        }
                                    }
                                    .pointerInput(safeTotalMs, totalWidthPx) {
                                        detectHorizontalDragGestures(
                                            onDragStart = { isRulerDragging = true },
                                            onDragEnd = { isRulerDragging = false },
                                            onDragCancel = { isRulerDragging = false }
                                        ) { change, _ ->
                                            change.consume()
                                            val targetMs = ((change.position.x / totalWidthPx).coerceIn(0f, 1f) * safeTotalMs).toLong()
                                            onSeekGlobalMs(targetMs)
                                        }
                                    }
                            ) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val secCount = (safeTotalMs / 1000L).toInt().coerceAtLeast(1)
                                    for (s in 0..secCount) {
                                        val x = (s * 1000f / safeTotalMs.toFloat()) * size.width
                                        val major = s % 2 == 0
                                        drawLine(
                                            color = Color(0xFF9CA3AF),
                                            start = Offset(x, if (major) 4f else 10f),
                                            end = Offset(x, size.height),
                                            strokeWidth = if (major) 2f else 1f
                                        )
                                    }
                                }
                                val secCount = (safeTotalMs / 1000L).toInt().coerceAtLeast(1)
                                for (s in 0..secCount step 2) {
                                    val xDp = computedWidthDp * (s * 1000f / safeTotalMs.toFloat())
                                    Text(
                                        text = "${s}s",
                                        fontSize = 8.sp,
                                        color = CueColors.InkMuted,
                                        modifier = Modifier.offset(x = xDp + 2.dp)
                                    )
                                }
                            }

                            // A2. 章节轨：按成片时间比例分段显示「序号 标题」，当前播放章节高亮；点击跳到章节起点
                            if (visibleChapters.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(chapterTrackH)
                                ) {
                                    visibleChapters.forEachIndexed { idx, ch ->
                                        val widthDp: Dp = computedWidthDp * ((ch.endMs - ch.startMs).coerceAtLeast(1L).toFloat() / safeTotalMs.toFloat())
                                        val isActiveChapter = idx == activeChapterIndex
                                        Box(
                                            modifier = Modifier
                                                .width(widthDp.coerceAtLeast(6.dp))
                                                .fillMaxHeight()
                                                .padding(horizontal = 1.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (isActiveChapter) CueColors.AccentViolet.copy(alpha = 0.22f) else CueColors.TintLavenderSoft)
                                                .border(
                                                    width = if (isActiveChapter) 1.5.dp else 1.dp,
                                                    color = if (isActiveChapter) CueColors.AccentViolet else CueColors.AccentViolet.copy(alpha = 0.35f),
                                                    shape = RoundedCornerShape(4.dp)
                                                )
                                                .clickable {
                                                    ch.clipIds.firstOrNull()?.let { onSelectClip(it) }
                                                    onSeekGlobalMs(ch.startMs)
                                                }
                                                .padding(horizontal = 3.dp),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            Text(
                                                text = "${idx + 1} ${ch.title}",
                                                fontSize = 8.sp,
                                                lineHeight = 9.sp,
                                                color = if (isActiveChapter) CueColors.AccentViolet else Color(0xFF7C3AED),
                                                fontWeight = if (isActiveChapter) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }

                            // A3. 声音高光轨（端侧声音启发式）：按成片时间比例显示高光块，点击跳转并选中对应片段
                            if (hasSoundTrack) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(soundTrackH)
                                ) {
                                    visibleSoundMarkers.forEach { marker ->
                                        val startFrac = (marker.globalStartMs.toFloat() / safeTotalMs.toFloat()).coerceIn(0f, 1f)
                                        val endFrac = (marker.globalEndMs.toFloat() / safeTotalMs.toFloat()).coerceIn(startFrac, 1f)
                                        val widthDp = (computedWidthDp * (endFrac - startFrac)).coerceAtLeast(46.dp)
                                        val maxOffsetDp = (computedWidthDp - widthDp).coerceAtLeast(0.dp)
                                        val xDp = (computedWidthDp * startFrac).coerceIn(0.dp, maxOffsetDp)
                                        val status = soundEventStatus(marker.event.type)
                                        val isActiveMarker = globalPosMs in marker.globalStartMs..marker.globalEndMs
                                        val shape = RoundedCornerShape(5.dp)
                                        Row(
                                            modifier = Modifier
                                                .offset(x = xDp)
                                                .width(widthDp)
                                                .fillMaxHeight()
                                                .clip(shape)
                                                .background(status.container)
                                                .border(if (isActiveMarker) 1.5.dp else 1.dp, status.border, shape)
                                                .clickable {
                                                    onSelectClip(marker.clipId)
                                                    onSeekGlobalMs(marker.globalStartMs)
                                                }
                                                .padding(horizontal = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            // 时间线高光块较窄：复合名称（如「碰杯/碗筷」）取主名称，避免短事件标签被截断
                                            val markerTitle = marker.event.type.displayName.substringBefore("/")
                                            Text(
                                                text = "${marker.event.type.shortLabel}·$markerTitle",
                                                fontSize = 8.sp,
                                                lineHeight = 9.sp,
                                                color = status.content,
                                                fontWeight = if (isActiveMarker) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }

                            // B. 轨道 1：主视频轨（多帧胶片条 + 高光标记点 + 人工锁定锁头 + 转场角标）
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(videoTrackH)
                            ) {
                                segments.forEachIndexed { idx, seg ->
                                    val widthDp: Dp = computedWidthDp * (seg.playbackDurationMs.toFloat() / safeTotalMs.toFloat())
                                    val isSelected = seg.clip.id == selectedClip?.id
                                    val isActive = idx == activeSegIndex
                                    val tr = ClipTransition.fromNameSafe(seg.clip.transitionType)
                                    val bookmarks = remember(seg.clip.bookmarksJson) {
                                        AudioBeatDetector.decodeLongListJson(seg.clip.bookmarksJson)
                                    }

                                    Box(
                                        modifier = Modifier
                                            .width(widthDp.coerceAtLeast(28.dp))
                                            .fillMaxHeight()
                                            .padding(horizontal = 1.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(CueColors.CardSurface)
                                            .border(
                                                width = if (isSelected) 2.dp else if (isActive) 1.5.dp else 1.dp,
                                                color = when {
                                                    isSelected -> CueColors.AccentBlue
                                                    isActive -> CueColors.AccentCoral
                                                    else -> CueColors.BorderHairline
                                                },
                                                shape = RoundedCornerShape(8.dp)
                                            )
                                            .clickable {
                                                onSelectClip(seg.clip.id)
                                                onSeekGlobalMs(seg.globalStartMs)
                                            }
                                    ) {
                                        // 胶片条：按片段真实视频文件的 trim 区间多帧取样（加载中 / 静态图回退单张缩略图）
                                        FilmstripClipBox(
                                            clip = seg.clip,
                                            sourceStartMs = seg.sourceStartMs,
                                            sourceEndMs = seg.sourceEndMs,
                                            playbackDurationMs = seg.playbackDurationMs,
                                            dpPerSecond = pxPerSec.value,
                                            frameWidthDp = filmstripFrameWidthDp,
                                            frameHeightDp = videoTrackH - 2.dp,
                                            modifier = Modifier.fillMaxSize(),
                                            cornerRadius = 8.dp
                                        )
                                        // 仅压暗底部以保证信息条可读，胶片画面本身保持清晰可见
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(
                                                    Brush.verticalGradient(
                                                        0f to Color(0x14000000),
                                                        0.55f to Color(0x26000000),
                                                        1f to Color(0xB3000000)
                                                    )
                                                )
                                        )
                                        // 底部信息条
                                        Row(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(horizontal = 4.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = String.format(Locale.US, "%.1fs", seg.playbackDurationMs / 1000f),
                                                fontSize = 8.sp,
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (kotlin.math.abs(seg.speed - 1.0f) > 0.05f) {
                                                Text(
                                                    text = "${seg.speed}x",
                                                    fontSize = 8.sp,
                                                    color = Color(0xFF93C5FD),
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                            if (seg.clip.volumeGain <= 0.02f) {
                                                Icon(
                                                    Icons.AutoMirrored.Outlined.VolumeOff,
                                                    contentDescription = "静音",
                                                    tint = Color(0xFFFCA5A5),
                                                    modifier = Modifier.size(9.dp)
                                                )
                                            }
                                            if (seg.clip.userLocked) {
                                                Icon(
                                                    Icons.Outlined.Lock,
                                                    contentDescription = "人工锁定",
                                                    tint = Color(0xFFFBBF24),
                                                    modifier = Modifier.size(9.dp)
                                                )
                                            }
                                            if (seg.clip.contributorTag.isNotBlank() && seg.clip.contributorTag != "主机位") {
                                                Text(
                                                    text = "伙伴",
                                                    fontSize = 7.sp,
                                                    color = Color(0xFF34D399),
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                        // 高光打点星标
                                        val srcSpan = (seg.sourceEndMs - seg.sourceStartMs).coerceAtLeast(1L)
                                        bookmarks.forEach { bmMs ->
                                            if (bmMs in seg.sourceStartMs..seg.sourceEndMs) {
                                                val frac = (bmMs - seg.sourceStartMs).toFloat() / srcSpan.toFloat()
                                                Box(
                                                    modifier = Modifier
                                                        .offset(x = widthDp * frac - 3.dp, y = 2.dp)
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(Color(0xFFFBBF24))
                                                )
                                            }
                                        }
                                        // 左侧转场徽章（点击可直接切转场）
                                        if (idx > 0) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.CenterStart)
                                                    .padding(start = 2.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(if (tr != ClipTransition.NONE) CueColors.AccentBlue else Color(0x99111318))
                                                    .clickable {
                                                        val allTr = ClipTransition.entries
                                                        val nextTr = allTr[(allTr.indexOf(tr) + 1) % allTr.size]
                                                        onSelectClip(seg.clip.id)
                                                        onUpdateTransition(seg.clip.id, nextTr)
                                                    }
                                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                                            ) {
                                                Text(
                                                    text = if (tr == ClipTransition.NONE) "切" else tr.displayName.take(2),
                                                    fontSize = 7.sp,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // C. 轨道 2：双语字幕轨（当前播放片段高亮）
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(subtitleTrackH)
                            ) {
                                segments.forEachIndexed { idx, seg ->
                                    val widthDp = computedWidthDp * (seg.playbackDurationMs.toFloat() / safeTotalMs.toFloat())
                                    val cues = subtitleCues.filter { it.clipId == seg.clip.id }
                                    val previewText = cues.firstOrNull()?.textZh?.ifBlank { cues.firstOrNull()?.textEn.orEmpty() }
                                        ?: seg.clip.subtitleDraft.ifBlank { seg.clip.voiceNote }
                                    Box(
                                        modifier = Modifier
                                            .width(widthDp.coerceAtLeast(28.dp))
                                            .fillMaxHeight()
                                            .padding(horizontal = 1.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(if (previewText.isNotBlank()) CueColors.AccentBlueSoft else CueColors.SurfaceMuted)
                                            .nleActiveCellHighlight(idx == activeSegIndex, RoundedCornerShape(5.dp))
                                            .clickable {
                                                onSelectClip(seg.clip.id)
                                                onEditSubtitle(seg.clip)
                                            }
                                            .padding(horizontal = 4.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Text(
                                            text = if (cues.size > 1) "${cues.size}句 · $previewText" else previewText.ifBlank { "无字幕" },
                                            fontSize = 8.sp,
                                            color = if (previewText.isNotBlank()) CueColors.AccentBlue else CueColors.InkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            // D. 轨道 3：音频 RMS 波形 + BGM 节拍轨 + 音效标记
                            val beatsMs = remember(customBgmBeatsJson, bgmTrack, safeTotalMs) {
                                val customBeats = AudioBeatDetector.decodeLongListJson(customBgmBeatsJson)
                                if (customBeats.isNotEmpty()) {
                                    customBeats.filter { it <= safeTotalMs }
                                } else if (bgmTrack.beatIntervalMs > 0L) {
                                    buildList {
                                        var t = bgmTrack.beatIntervalMs / 2L
                                        while (t < safeTotalMs) {
                                            add(t)
                                            t += bgmTrack.beatIntervalMs
                                        }
                                    }
                                } else emptyList()
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(audioTrackH)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(CueColors.TintMintSoft)
                            ) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    segments.forEachIndexed { idx, seg ->
                                        val widthDp = computedWidthDp * (seg.playbackDurationMs.toFloat() / safeTotalMs.toFloat())
                                        val bars = remember(seg.clip.waveformJson) {
                                            AudioBeatDetector.decodeFloatListJson(seg.clip.waveformJson)
                                                .ifEmpty { List(16) { 0.25f } }
                                        }
                                        val clipSfx = sfxEvents.filter { it.clipId == seg.clip.id }
                                        Box(
                                            modifier = Modifier
                                                .width(widthDp.coerceAtLeast(28.dp))
                                                .fillMaxHeight()
                                                .padding(horizontal = 1.dp)
                                                .clip(RoundedCornerShape(5.dp))
                                                .nleActiveCellHighlight(idx == activeSegIndex, RoundedCornerShape(5.dp))
                                        ) {
                                            Canvas(modifier = Modifier.fillMaxSize()) {
                                                val count = bars.size.coerceAtLeast(1)
                                                val barW = (size.width / count).coerceAtLeast(2f)
                                                val midY = size.height / 2f
                                                bars.forEachIndexed { bIdx, amp ->
                                                    val barH = (amp * size.height * 0.78f).coerceAtLeast(3f)
                                                    drawRect(
                                                        color = if (seg.clip.volumeGain <= 0.02f) {
                                                            Color(0xFF9CA3AF)
                                                        } else {
                                                            Color(0xFF10B981)
                                                        },
                                                        topLeft = Offset(bIdx * barW + 0.5f, midY - barH / 2f),
                                                        size = Size((barW - 1.5f).coerceAtLeast(1f), barH)
                                                    )
                                                }
                                            }
                                            // SFX 圆点标记
                                            clipSfx.forEach { ev ->
                                                val frac = (ev.atOffsetMs.toFloat() / seg.playbackDurationMs.toFloat()).coerceIn(0f, 0.95f)
                                                Box(
                                                    modifier = Modifier
                                                        .offset(x = widthDp * frac, y = 2.dp)
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(CueColors.AccentAmber)
                                                        .clickable { onDeleteSfxEvent(ev.id) }
                                                        .padding(horizontal = 3.dp)
                                                ) {
                                                    Text(SfxType.fromNameSafe(ev.sfxType).displayName.take(2), fontSize = 7.sp, color = Color.White)
                                                }
                                            }
                                        }
                                    }
                                }
                                // BGM 鼓点卡点竖线
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    beatsMs.forEach { bMs ->
                                        val bx = (bMs.toFloat() / safeTotalMs.toFloat()) * size.width
                                        drawLine(
                                            color = Color(0x882563EB),
                                            start = Offset(bx, 0f),
                                            end = Offset(bx, size.height),
                                            strokeWidth = 2f
                                        )
                                    }
                                }
                                val bgmLabel = when {
                                    customBgmName.isNotBlank() -> "$customBgmName (${customBgmBpm}BPM)"
                                    bgmTrack != BgmTrack.NONE -> bgmTrack.displayName
                                    else -> "原声波形轨"
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    if (customBgmName.isNotBlank() || bgmTrack != BgmTrack.NONE) {
                                        Icon(
                                            imageVector = CueLineIcons.MusicNote,
                                            contentDescription = null,
                                            tint = CueColors.AccentEmerald,
                                            modifier = Modifier.size(10.dp)
                                        )
                                        Spacer(Modifier.width(3.dp))
                                    }
                                    Text(
                                        text = bgmLabel,
                                        fontSize = 8.sp,
                                        color = CueColors.AccentEmerald,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            // E. 轨道 4：矢量动效贴纸轨（当前播放片段高亮）
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(motionTrackH)
                            ) {
                                segments.forEachIndexed { idx, seg ->
                                    val widthDp = computedWidthDp * (seg.playbackDurationMs.toFloat() / safeTotalMs.toFloat())
                                    val clipMotions = motionOverlays.filter { it.clipId == seg.clip.id }
                                    Box(
                                        modifier = Modifier
                                            .width(widthDp.coerceAtLeast(28.dp))
                                            .fillMaxHeight()
                                            .padding(horizontal = 1.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(if (clipMotions.isNotEmpty()) CueColors.TintLavenderSoft else CueColors.SurfaceMuted)
                                            .nleActiveCellHighlight(idx == activeSegIndex, RoundedCornerShape(5.dp))
                                            .clickable {
                                                onSelectClip(seg.clip.id)
                                                activeTool = NleInspectorTool.ADD_EFFECT
                                            }
                                            .padding(horizontal = 4.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        val firstMotion = clipMotions.firstOrNull()
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (firstMotion != null) {
                                                Icon(
                                                    imageVector = CueLineIcons.AiTune,
                                                    contentDescription = null,
                                                    tint = Color(0xFF7C3AED),
                                                    modifier = Modifier.size(10.dp)
                                                )
                                                Spacer(Modifier.width(3.dp))
                                            }
                                            Text(
                                                text = firstMotion?.title ?: "+ 动效",
                                                fontSize = 8.sp,
                                                color = if (firstMotion != null) Color(0xFF7C3AED) else CueColors.InkMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // F. 贯穿 4 条轨道的实时播放头：偏移在布局阶段读取进度 State（随 40ms 回调平滑移动），顶部带三角把手
                        Box(
                            modifier = Modifier
                                .offset {
                                    val x = TimelineFollowLogic
                                        .playheadX(playheadMsState.longValue, safeTotalMs, totalWidthPx)
                                        .roundToInt()
                                        .coerceIn(0, totalWidthInt)
                                    IntOffset((x - 6.dp.toPx()).roundToInt(), 0)
                                }
                                .width(12.dp)
                                .height(playheadHeight)
                        ) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .width(2.dp)
                                    .fillMaxHeight()
                                    .background(CueColors.AccentCoral)
                            )
                            val playheadColor = CueColors.AccentCoral
                            Canvas(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(8.dp)
                            ) {
                                val cx = size.width / 2f
                                val half = 5.dp.toPx()
                                val triangle = Path().apply {
                                    moveTo(cx - half, 0f)
                                    lineTo(cx + half, 0f)
                                    lineTo(cx, size.height)
                                    close()
                                }
                                drawPath(triangle, playheadColor)
                            }
                        }
                    }
                }
            }
        }

        // 3. 剪映式底部上下文工具栏（针对当前选中片段）
        if (selectedClip != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                NleDockButton(
                    icon = Icons.Outlined.Tune,
                    label = "区间",
                    active = activeTool == NleInspectorTool.TRIM,
                    onClick = { activeTool = if (activeTool == NleInspectorTool.TRIM) NleInspectorTool.NONE else NleInspectorTool.TRIM }
                )
                NleDockButton(
                    icon = Icons.Outlined.Speed,
                    label = "${selectedClip.speed}x",
                    active = activeTool == NleInspectorTool.SPEED || kotlin.math.abs(selectedClip.speed - 1f) > 0.05f,
                    onClick = { activeTool = if (activeTool == NleInspectorTool.SPEED) NleInspectorTool.NONE else NleInspectorTool.SPEED }
                )
                NleDockButton(
                    icon = if (selectedClip.volumeGain <= 0.02f) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                    label = if (selectedClip.volumeGain <= 0.02f) "静音" else "音量",
                    active = activeTool == NleInspectorTool.VOLUME,
                    onClick = { activeTool = if (activeTool == NleInspectorTool.VOLUME) NleInspectorTool.NONE else NleInspectorTool.VOLUME }
                )
                NleDockButton(
                    icon = Icons.Outlined.SwapHoriz,
                    label = ClipTransition.fromNameSafe(selectedClip.transitionType).displayName,
                    active = activeTool == NleInspectorTool.TRANSITION,
                    onClick = { activeTool = if (activeTool == NleInspectorTool.TRANSITION) NleInspectorTool.NONE else NleInspectorTool.TRANSITION }
                )
                NleDockButton(
                    icon = Icons.Outlined.AutoAwesome,
                    label = "贴纸音效",
                    active = activeTool == NleInspectorTool.ADD_EFFECT,
                    onClick = { activeTool = if (activeTool == NleInspectorTool.ADD_EFFECT) NleInspectorTool.NONE else NleInspectorTool.ADD_EFFECT }
                )
                NleDockButton(
                    icon = Icons.Outlined.Edit,
                    label = "字幕",
                    active = false,
                    onClick = { onEditSubtitle(selectedClip) }
                )
                NleDockButton(
                    icon = Icons.Outlined.Subtitles,
                    label = "删水词",
                    active = false,
                    onClick = { onOpenWordTranscript(selectedClip) }
                )
                NleDockButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    label = "左移",
                    active = false,
                    onClick = { onMoveOrder(selectedClip.id, -1) }
                )
                NleDockButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowForward,
                    label = "右移",
                    active = false,
                    onClick = { onMoveOrder(selectedClip.id, 1) }
                )
                NleDockButton(
                    icon = Icons.Outlined.ColorLens,
                    label = "调色",
                    active = activeTool == NleInspectorTool.COLOR || kotlin.math.abs(selectedClip.brightness) > 0.01f || kotlin.math.abs(selectedClip.contrast - 1f) > 0.01f || kotlin.math.abs(selectedClip.saturation - 1f) > 0.01f || selectedClip.vignette > 0.01f,
                    onClick = { activeTool = if (activeTool == NleInspectorTool.COLOR) NleInspectorTool.NONE else NleInspectorTool.COLOR }
                )
                NleDockButton(
                    icon = Icons.Outlined.CropRotate,
                    label = "变换",
                    active = activeTool == NleInspectorTool.TRANSFORM || selectedClip.rotationDeg != 0 || selectedClip.mirrorHorizontal || kotlin.math.abs(selectedClip.scaleZoom - 1f) > 0.01f,
                    onClick = { activeTool = if (activeTool == NleInspectorTool.TRANSFORM) NleInspectorTool.NONE else NleInspectorTool.TRANSFORM }
                )
                NleDockButton(
                    icon = Icons.Outlined.MovieFilter,
                    label = "运镜",
                    active = activeTool == NleInspectorTool.KEN_BURNS || KenBurnsMode.fromNameSafe(selectedClip.kenBurnsMode) != KenBurnsMode.NONE,
                    onClick = { activeTool = if (activeTool == NleInspectorTool.KEN_BURNS) NleInspectorTool.NONE else NleInspectorTool.KEN_BURNS }
                )
                NleDockButton(
                    icon = Icons.Outlined.ContentCopy,
                    label = "复制",
                    active = false,
                    onClick = { onDuplicateClip(selectedClip.id) }
                )
                NleDockButton(
                    icon = Icons.Outlined.CameraAlt,
                    label = "定格",
                    active = false,
                    onClick = {
                        val tMs = if (activeClipId == selectedClip.id) clipLocalSourceMs else selectedClip.trimStartMs
                        onFreezeFrameAt(selectedClip, tMs)
                    }
                )
                NleDockButton(
                    icon = if (selectedClip.userLocked) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                    label = if (selectedClip.userLocked) "已锁定" else "锁定",
                    active = selectedClip.userLocked,
                    onClick = { onToggleUserLock(selectedClip.id, !selectedClip.userLocked) }
                )
                NleDockButton(
                    icon = Icons.Outlined.RestartAlt,
                    label = "重置",
                    active = false,
                    onClick = { onResetClipEdits(selectedClip.id) }
                )
                NleDockButton(
                    icon = Icons.Outlined.DeleteOutline,
                    label = if (selectedClip.includeInEdit) "移出" else "启用",
                    active = !selectedClip.includeInEdit,
                    onClick = { onToggleInclude(selectedClip.id, !selectedClip.includeInEdit) }
                )
            }

            // 4. 展开的微调子面板
            AnimatedVisibility(visible = activeTool != NleInspectorTool.NONE) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(CueColors.SurfaceMuted)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    when (activeTool) {
                        NleInspectorTool.TRIM -> {
                            val maxDur = selectedClip.durationMs.toFloat().coerceAtLeast(1000f)
                            val curEnd = (if (selectedClip.trimEndMs > 0L) selectedClip.trimEndMs else selectedClip.durationMs)
                                .toFloat()
                                .coerceIn(500f, maxDur)
                            val curStart = selectedClip.trimStartMs.toFloat().coerceIn(0f, (curEnd - 500f).coerceAtLeast(0f))
                            var sliderRange by remember(selectedClip.id, selectedClip.trimStartMs, selectedClip.trimEndMs) {
                                mutableStateOf(curStart..curEnd)
                            }
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "片段 #${selectedClip.timelineOrder + 1} 入出点：%.1fs ~ %.1fs (总长 %.1fs)",
                                    sliderRange.start / 1000f,
                                    sliderRange.endInclusive / 1000f,
                                    maxDur / 1000f
                                ),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.AccentBlue
                            )
                            RangeSlider(
                                value = sliderRange,
                                onValueChange = { next ->
                                    if (next.endInclusive - next.start >= 500f) sliderRange = next
                                },
                                valueRange = 0f..maxDur,
                                onValueChangeFinished = {
                                    onUpdateTrim(selectedClip.id, sliderRange.start.toLong(), sliderRange.endInclusive.toLong())
                                }
                            )
                        }

                        NleInspectorTool.SPEED -> {
                            Text(
                                text = "变速倍率（音画同步）：${selectedClip.speed}x",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f), key = { it }) { spd ->
                                    val sel = kotlin.math.abs(selectedClip.speed - spd) < 0.05f
                                    StudioPill(
                                        onClick = { onUpdateSpeed(selectedClip.id, spd) },
                                        containerColor = if (sel) CueColors.InkPrimary else CueColors.CardSurface,
                                        horizontalPadding = 10.dp,
                                        verticalPadding = 5.dp
                                    ) {
                                        Text(
                                            text = "${spd}x",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (sel) CueColors.OnInkPrimary else CueColors.InkPrimary
                                        )
                                    }
                                }
                            }
                        }

                        NleInspectorTool.VOLUME -> {
                            var volDraft by remember(selectedClip.id, selectedClip.volumeGain) {
                                mutableFloatStateOf(selectedClip.volumeGain.coerceIn(0f, 1.5f))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "原声音量：${(volDraft * 100).roundToInt()}%",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CueColors.InkPrimary
                                )
                                StudioPill(
                                    onClick = {
                                        val next = if (volDraft <= 0.02f) 1.0f else 0f
                                        volDraft = next
                                        onUpdateVolume(selectedClip.id, next)
                                    },
                                    containerColor = CueColors.CardSurface,
                                    horizontalPadding = 8.dp,
                                    verticalPadding = 4.dp
                                ) {
                                    Text(if (volDraft <= 0.02f) "恢复原声" else "一键静音", fontSize = 10.sp, color = CueColors.AccentBlue)
                                }
                            }
                            Slider(
                                value = volDraft.coerceIn(0f, 1.5f),
                                onValueChange = { volDraft = it.coerceIn(0f, 1.5f) },
                                valueRange = 0f..1.5f,
                                onValueChangeFinished = { onUpdateVolume(selectedClip.id, volDraft.coerceIn(0f, 1.5f)) }
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val fadePresets = listOf(0L to "无淡入淡出", 400L to "淡入淡出0.4s", 800L to "柔和0.8s", 1400L to "电影1.4s")
                                items(fadePresets, key = { it.first }) { (fMs, fLabel) ->
                                    val sel = selectedClip.audioFadeInMs == fMs && selectedClip.audioFadeOutMs == fMs
                                    StudioPill(
                                        onClick = { onUpdateAudioFades(selectedClip.id, fMs, fMs) },
                                        containerColor = if (sel) CueColors.AccentBlue else CueColors.CardSurface,
                                        horizontalPadding = 9.dp,
                                        verticalPadding = 4.dp,
                                        cornerRadius = 8.dp
                                    ) {
                                        Text(fLabel, fontSize = 10.sp, color = if (sel) Color.White else CueColors.InkPrimary, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }

                        NleInspectorTool.COLOR -> {
                            var bDraft by remember(selectedClip.id, selectedClip.brightness) { mutableFloatStateOf(selectedClip.brightness.coerceIn(-0.35f, 0.35f)) }
                            var cDraft by remember(selectedClip.id, selectedClip.contrast) { mutableFloatStateOf(selectedClip.contrast.coerceIn(0.6f, 1.5f)) }
                            var sDraft by remember(selectedClip.id, selectedClip.saturation) { mutableFloatStateOf(selectedClip.saturation.coerceIn(0f, 1.6f)) }
                            var vDraft by remember(selectedClip.id, selectedClip.vignette) { mutableFloatStateOf(selectedClip.vignette.coerceIn(0f, 0.6f)) }
                            Text(
                                text = String.format(Locale.US, "片段级精细调色：亮度 %+.2f · 对比 %.2fx · 饱和 %.2fx · 暗角 %.2f", bDraft, cDraft, sDraft, vDraft),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("亮度", fontSize = 10.sp, color = CueColors.InkSecondary)
                                    Slider(value = bDraft.coerceIn(-0.35f, 0.35f), onValueChange = { bDraft = it.coerceIn(-0.35f, 0.35f) }, valueRange = -0.35f..0.35f,
                                        onValueChangeFinished = { onUpdateColorAdjust(selectedClip.id, bDraft, cDraft, sDraft, vDraft) })
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("对比度", fontSize = 10.sp, color = CueColors.InkSecondary)
                                    Slider(value = cDraft.coerceIn(0.6f, 1.5f), onValueChange = { cDraft = it.coerceIn(0.6f, 1.5f) }, valueRange = 0.6f..1.5f,
                                        onValueChangeFinished = { onUpdateColorAdjust(selectedClip.id, bDraft, cDraft, sDraft, vDraft) })
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("饱和度", fontSize = 10.sp, color = CueColors.InkSecondary)
                                    Slider(value = sDraft.coerceIn(0f, 1.6f), onValueChange = { sDraft = it.coerceIn(0f, 1.6f) }, valueRange = 0f..1.6f,
                                        onValueChangeFinished = { onUpdateColorAdjust(selectedClip.id, bDraft, cDraft, sDraft, vDraft) })
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("电影暗角", fontSize = 10.sp, color = CueColors.InkSecondary)
                                    Slider(value = vDraft.coerceIn(0f, 0.6f), onValueChange = { vDraft = it.coerceIn(0f, 0.6f) }, valueRange = 0f..0.6f,
                                        onValueChangeFinished = { onUpdateColorAdjust(selectedClip.id, bDraft, cDraft, sDraft, vDraft) })
                                }
                            }
                        }

                        NleInspectorTool.TRANSFORM -> {
                            Text(
                                text = "构图几何变换：旋转 ${selectedClip.rotationDeg}° · ${if (selectedClip.mirrorHorizontal) "已镜像" else "正常"} · 缩放 ${String.format(Locale.US, "%.2fx", selectedClip.scaleZoom)}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                item {
                                    StudioPill(
                                        onClick = {
                                            val nextRot = (selectedClip.rotationDeg + 90) % 360
                                            onUpdateTransform(selectedClip.id, nextRot, selectedClip.mirrorHorizontal, selectedClip.scaleZoom)
                                        },
                                        containerColor = CueColors.CardSurface,
                                        horizontalPadding = 10.dp,
                                        verticalPadding = 5.dp,
                                        cornerRadius = 8.dp
                                    ) { Text("旋转 +90°", fontSize = 11.sp, color = CueColors.InkPrimary, maxLines = 1, softWrap = false) }
                                }
                                item {
                                    StudioPill(
                                        onClick = {
                                            onUpdateTransform(selectedClip.id, selectedClip.rotationDeg, !selectedClip.mirrorHorizontal, selectedClip.scaleZoom)
                                        },
                                        containerColor = if (selectedClip.mirrorHorizontal) CueColors.AccentBlue else CueColors.CardSurface,
                                        horizontalPadding = 10.dp,
                                        verticalPadding = 5.dp,
                                        cornerRadius = 8.dp
                                    ) { Text("水平镜像", fontSize = 11.sp, color = if (selectedClip.mirrorHorizontal) Color.White else CueColors.InkPrimary, maxLines = 1, softWrap = false) }
                                }
                                items(listOf(1.0f, 1.15f, 1.35f, 1.6f), key = { it }) { z ->
                                    val sel = kotlin.math.abs(selectedClip.scaleZoom - z) < 0.05f
                                    StudioPill(
                                        onClick = { onUpdateTransform(selectedClip.id, selectedClip.rotationDeg, selectedClip.mirrorHorizontal, z) },
                                        containerColor = if (sel) CueColors.InkPrimary else CueColors.CardSurface,
                                        horizontalPadding = 10.dp,
                                        verticalPadding = 5.dp,
                                        cornerRadius = 8.dp
                                    ) { Text("${z}x", fontSize = 11.sp, color = if (sel) CueColors.OnInkPrimary else CueColors.InkPrimary, maxLines = 1, softWrap = false) }
                                }
                            }
                        }

                        NleInspectorTool.KEN_BURNS -> {
                            Text(
                                text = "动态 Ken Burns 推拉运镜（无需换镜即可拍出缓慢推进电影感）",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(KenBurnsMode.entries, key = { it.name }) { kb ->
                                    val sel = KenBurnsMode.fromNameSafe(selectedClip.kenBurnsMode) == kb
                                    StudioPill(
                                        onClick = { onUpdateKenBurns(selectedClip.id, kb) },
                                        containerColor = if (sel) CueColors.AccentBlue else CueColors.CardSurface,
                                        horizontalPadding = 10.dp,
                                        verticalPadding = 5.dp,
                                        cornerRadius = 8.dp
                                    ) { Text(kb.displayName, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (sel) Color.White else CueColors.InkPrimary, maxLines = 1, softWrap = false) }
                                }
                            }
                        }

                        NleInspectorTool.TRANSITION -> {
                            Text(
                                text = "片段入场转场效果",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(ClipTransition.entries, key = { it.name }) { tr ->
                                    val sel = ClipTransition.fromNameSafe(selectedClip.transitionType) == tr
                                    StudioPill(
                                        onClick = { onUpdateTransition(selectedClip.id, tr) },
                                        containerColor = if (sel) CueColors.AccentBlue else CueColors.CardSurface,
                                        horizontalPadding = 10.dp,
                                        verticalPadding = 5.dp
                                    ) {
                                        Text(
                                            text = tr.displayName,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (sel) Color.White else CueColors.InkPrimary
                                        )
                                    }
                                }
                            }
                        }

                        NleInspectorTool.ADD_EFFECT -> {
                            Text(
                                text = "叠加矢量动效 / 短音效，或将当前帧生成「创意风格定格卡」",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(listOf(CreativeFrameStyle.COMIC_INK, CreativeFrameStyle.WATERCOLOR, CreativeFrameStyle.POLAROID_FILM), key = { it.name }) { cStyle ->
                                    StudioPill(
                                        onClick = { onCreateStylizedCard(selectedClip, clipLocalSourceMs, cStyle) },
                                        containerColor = CueColors.TintLavenderSoft,
                                        horizontalPadding = 9.dp,
                                        verticalPadding = 5.dp
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = CueLineIcons.AiTune,
                                                contentDescription = null,
                                                tint = Color(0xFF7C3AED),
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("${cStyle.displayName}卡", fontSize = 10.sp, color = Color(0xFF7C3AED), fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                items(MotionType.entries, key = { it.name }) { mt ->
                                    StudioPill(
                                        onClick = {
                                            val title = selectedClip.voiceNote.take(10)
                                                .ifBlank { ShotType.fromNameSafe(selectedClip.shotType).label }
                                            onAddMotionOverlay(selectedClip.id, mt, title)
                                        },
                                        containerColor = CueColors.AccentBlueSoft,
                                        horizontalPadding = 9.dp,
                                        verticalPadding = 5.dp
                                    ) {
                                        Text("+ ${mt.displayName}", fontSize = 10.sp, color = CueColors.AccentBlue, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                items(listOf(SfxType.WHOOSH, SfxType.POP, SfxType.DING, SfxType.SHIMMER), key = { it.name }) { sfx ->
                                    StudioPill(
                                        onClick = {
                                            val atOffset = (clipLocalSourceMs - selectedClip.trimStartMs).coerceAtLeast(100L)
                                            onAddSfxEvent(selectedClip.id, sfx, atOffset)
                                        },
                                        containerColor = CueColors.TintMintSoft,
                                        horizontalPadding = 9.dp,
                                        verticalPadding = 5.dp
                                    ) {
                                        Text("+ ${sfx.displayName}", fontSize = 10.sp, color = CueColors.AccentEmerald, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        NleInspectorTool.NONE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun NleDockButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) CueColors.AccentBlueSoft else CueColors.SurfaceMuted)
            .border(
                width = 1.dp,
                color = if (active) CueColors.AccentBlue else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) CueColors.AccentBlue else CueColors.InkPrimary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) CueColors.AccentBlue else CueColors.InkPrimary,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * 当前播放位置所在片段的轨道格高亮（珊瑚色描边 + 轻微底色），用于字幕 / 音频 / 动效轨，
 * 与播放头颜色一致，便于一眼定位“正在播放”的片段。
 */
@Composable
private fun Modifier.nleActiveCellHighlight(isActive: Boolean, shape: Shape): Modifier {
    if (!isActive) return this
    return this
        .background(CueColors.AccentCoral.copy(alpha = 0.10f), shape)
        .border(1.5.dp, CueColors.AccentCoral, shape)
}

private fun formatTimecode(ms: Long): String {
    val totalTenths = (ms.coerceAtLeast(0L) / 100L)
    val sec = (totalTenths / 10L) % 60L
    val min = totalTenths / 600L
    val tenth = totalTenths % 10L
    return String.format(Locale.US, "%02d:%02d.%d", min, sec, tenth)
}
