package com.cuelens.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.outlined.AspectRatio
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
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.MovieFilter
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
import com.cuelens.app.ui.theme.CueDimens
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
    val soundHighlights: List<TimelineSoundHighlight> = emptyList(),
    /** 任务卡 03：由会话持有的缩放倍率（切页 / 列表滚出再回来仍保持）。 */
    val timelineScale: Float = 1.0f,
    /** 由会话持有的微调面板名（[NleInspectorTool] 的 name；空为未展开），返回键先关该面板。 */
    val inspectorToolName: String? = null,
    /** 首次组合时恢复的横向滚动偏移（像素，仅恢复时读取一次）。 */
    val initialScrollX: Int = 0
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
    val onResetClipEdits: (clipId: Long) -> Unit = {},
    /** 任务卡 03：缩放倍率 / 微调面板 / 横向滚动偏移的会话持久化回调。 */
    val onTimelineScaleChange: (Float) -> Unit = {},
    val onInspectorToolChange: (String?) -> Unit = {},
    val onHorizontalScrollChange: (Int) -> Unit = {}
)

/** 双指缩放：锚点 = 手势中点对应的时间(ms) + 该时间在可视区里的横坐标；等新内容宽度完成布局后滚回同一位置。 */
private data class ZoomAnchorRequest(
    val anchorTimeMs: Long,
    val anchorViewportX: Float,
    val scale: Float,
    val seq: Int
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
    // 与预览「整片 X.Xs」共用同一总时长口径：空工程（0 段）显示 00:00.0，不虚构 1 秒下限
    val safeTotalMs = NleTimelineFormat.sequenceTotalMs(segments.lastOrNull()?.globalEndMs ?: totalDurationMs)

    val selectedClip = remember(clips, selectedClipId, activeClipId, includedClips) {
        clips.firstOrNull { it.id == selectedClipId }
            ?: clips.firstOrNull { it.id == activeClipId }
            ?: includedClips.firstOrNull()
            ?: clips.firstOrNull()
    }
    val onTimelineScaleChange = actions.onTimelineScaleChange
    val onInspectorToolChange = actions.onInspectorToolChange
    val onHorizontalScrollChange = actions.onHorizontalScrollChange
    val timelineScale = NleZoomMath.clampScale(state.timelineScale)
    val activeTool = NleInspectorTool.entries.firstOrNull { it.name == state.inspectorToolName } ?: NleInspectorTool.NONE
    val selectTool: (NleInspectorTool) -> Unit = { tool ->
        onInspectorToolChange(if (tool == NleInspectorTool.NONE) null else tool.name)
    }
    val density = LocalDensity.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val pxPerSec = (NleZoomMath.BASE_DP_PER_SECOND * timelineScale).dp
    val rulerTrackH = 22.dp
    val videoTrackH = if (isExpandedLayout) 64.dp else 48.dp
    val subtitleTrackH = if (isExpandedLayout) 26.dp else 22.dp
    val audioTrackH = if (isExpandedLayout) 38.dp else 34.dp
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
    // 播放头贯穿：标尺 + 章节轨 + 音轨 + 视频 / 字幕 / 音频 / 动效轨 + 间距（与 Column 实际高度一致）
    val trackGap = 5.dp
    val playheadHeight = rulerTrackH + videoTrackH + subtitleTrackH + audioTrackH + motionTrackH + trackGap * 4 +
        (if (hasChapters) chapterTrackH + trackGap else 0.dp) +
        (if (hasSoundTrack) soundTrackH + trackGap else 0.dp)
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

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // 时间线卡片内宽 = 外宽 - 卡片左右 padding 12dp × 2；与轨道画布、标尺、跟随窗口共用同一可视宽度
        val viewportWidthDp = (maxWidth - 24.dp).coerceAtLeast(0.dp)
        val viewportWidthPx = with(density) { viewportWidthDp.toPx() }.roundToInt().coerceAtLeast(1)
        val computedWidthDp = NleZoomMath.contentWidthDp(viewportWidthDp.value, timelineScale, safeTotalMs).dp
        val totalWidthPx = with(density) { computedWidthDp.toPx() }.coerceAtLeast(1f)
        val totalWidthInt = totalWidthPx.roundToInt().coerceAtLeast(1)
        val followEdgeMarginPx = with(density) { 6.dp.roundToPx() }
        val hScroll = rememberScrollState(initial = state.initialScrollX)
        val isUserDragging by hScroll.interactionSource.collectIsDraggedAsState()
        var isRulerDragging by remember { mutableStateOf(false) }
        var isProgrammaticScroll by remember { mutableStateOf(false) }
        var userPointerActive by remember { mutableStateOf(false) }
        var isPinching by remember { mutableStateOf(false) }
        var pendingZoomAnchor by remember { mutableStateOf<ZoomAnchorRequest?>(null) }
        val zoomSeqState = remember { mutableIntStateOf(0) }
        var showMoreMenu by remember { mutableStateOf(false) }

        val latestTotalWidthPx by rememberUpdatedState(totalWidthPx)
        val latestComputedWidthPx by rememberUpdatedState(totalWidthPx)
        val latestSafeTotalMs by rememberUpdatedState(safeTotalMs)
        val latestTimelineScale by rememberUpdatedState(timelineScale)
        val latestOnScaleChange by rememberUpdatedState(onTimelineScaleChange)

        fun anchorZoomTo(requestedScale: Float, anchorTimeMs: Long, anchorViewportX: Float) {
            val next = NleZoomMath.clampScale(requestedScale)
            if (kotlin.math.abs(next - timelineScale) < 0.001f) return
            zoomSeqState.intValue += 1
            pendingZoomAnchor = ZoomAnchorRequest(
                anchorTimeMs = anchorTimeMs.coerceIn(0L, safeTotalMs.coerceAtLeast(0L)),
                anchorViewportX = anchorViewportX,
                scale = next,
                seq = zoomSeqState.intValue
            )
            onTimelineScaleChange(next)
        }

        // 加减按钮：以当前播放头时间为锚（播放头不在可视区时锚在最近边缘）
        fun zoomByStep(delta: Float) {
            val next = NleZoomMath.stepScale(timelineScale, delta)
            if (kotlin.math.abs(next - timelineScale) < 0.001f) return
            val playheadX = TimelineFollowLogic.playheadX(globalPosMs, safeTotalMs, totalWidthPx)
            val viewportX = (playheadX - hScroll.value).coerceIn(0f, viewportWidthPx.toFloat())
            anchorZoomTo(next, globalPosMs, viewportX)
        }

        fun resetZoom() {
            val playheadX = TimelineFollowLogic.playheadX(globalPosMs, safeTotalMs, totalWidthPx)
            val viewportX = (playheadX - hScroll.value).coerceIn(0f, viewportWidthPx.toFloat())
            anchorZoomTo(1.0f, globalPosMs, viewportX)
        }

        fun splitSelectedAtPlayhead() {
            val target = selectedClip ?: return
            val seg = selectedSeg ?: return
            val splitAt = if (activeClipId == target.id &&
                clipLocalSourceMs in (seg.sourceStartMs + 500L)..(seg.sourceEndMs - 500L)
            ) {
                clipLocalSourceMs
            } else {
                (seg.sourceStartMs + seg.sourceEndMs) / 2L
            }
            onSplitClipAt(target.id, splitAt)
        }

        // 横向滚动位置写入会话（普通字段，不触发重组），回到剪辑台 / 切页返回后恢复
        LaunchedEffect(hScroll) {
            snapshotFlow { hScroll.value }.collect { onHorizontalScrollChange(it) }
        }

        // 缩放锚点：等新内容宽度完成布局后，把锚点时间滚回同一可视横坐标，避免缩放后视线跳走
        LaunchedEffect(pendingZoomAnchor, totalWidthPx) {
            val req = pendingZoomAnchor ?: return@LaunchedEffect
            val expectedMax = (latestComputedWidthPx.roundToInt() - viewportWidthPx).coerceAtLeast(0)
            withTimeoutOrNull(400L) {
                snapshotFlow { hScroll.maxValue }.first { it == expectedMax }
            }
            val target = NleZoomMath.anchoredScrollX(
                anchorTimeMs = req.anchorTimeMs,
                totalDurationMs = safeTotalMs,
                newContentWidthPx = latestComputedWidthPx,
                anchorViewportX = req.anchorViewportX,
                viewportWidthPx = viewportWidthPx
            )
            isProgrammaticScroll = true
            try {
                hScroll.scrollTo(target)
            } finally {
                isProgrammaticScroll = false
            }
            if (pendingZoomAnchor === req) pendingZoomAnchor = null
        }

        // 播放联动跟随：播放头越出跟随窗口（播放中）或跑出可视区（暂停 / 跳转）时，动画滚动到锚点；
        // 单指按住 / 拖动时间线或标尺、双指缩放、惯性滑动期间暂停跟随，松手（惯性结束）后自动恢复。
        LaunchedEffect(
            hScroll, totalWidthInt, viewportWidthPx, safeTotalMs,
            isUserDragging, isRulerDragging, isPlaying, isPinching, userPointerActive
        ) {
            val mode = TimelineFollowLogic.modeFor(isPlaying)
            snapshotFlow { playheadMsState.longValue }.collect { posMs ->
                if (!TimelineFollowLogic.shouldApplyFollow(
                        isUserDragging, isRulerDragging, hScroll.isScrollInProgress, isProgrammaticScroll,
                        isPinching = isPinching, userPointerActive = userPointerActive
                    )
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

        StudioCard(cornerRadius = 20.dp, contentPadding = 12.dp) {
            // 1. 顶部走带与主工具条：播放 · 时间码 · 分割 · 撤销 · 更多 始终一行可触达（热区 ≥ 48dp）；
            //    次要操作（缩放加减 / 画幅 / 自动卡点）在常规宽度另起一行直接展示，短屏与窄屏收进「更多」菜单。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(CueDimens.touchTarget)
                        .clip(CircleShape)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = if (isPlaying) "暂停播放" else "播放",
                            onClick = onTogglePlayPause
                        )
                        .semantics { contentDescription = if (isPlaying) "暂停播放" else "播放时间线" },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(CueColors.InkPrimary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = CueColors.OnInkPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                // 与预览「整片 X.Xs」共用 NleTimelineFormat（同一时长与四舍五入规则）
                Column(modifier = Modifier.weight(1f).padding(horizontal = 3.dp)) {
                    if (NleToolbarLayout.twoLineTimecode(viewportWidthDp.value)) {
                        Text(
                            text = NleTimelineFormat.formatCompactCurrent(globalPosMs),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = NleTimelineFormat.formatCompactTotal(safeTotalMs),
                            fontSize = 10.sp,
                            color = CueColors.InkSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                    } else {
                        Text(
                            text = NleTimelineFormat.formatClockLine(globalPosMs, safeTotalMs),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                NlePrimaryToolButton(
                    icon = Icons.Outlined.ContentCut,
                    label = "分割",
                    contentDescription = if (canSplitSelected) "在播放头处分割片段" else "分割（当前片段过短或未选中）",
                    enabled = canSplitSelected,
                    onClick = { splitSelectedAtPlayhead() }
                )
                NlePrimaryToolButton(
                    icon = Icons.AutoMirrored.Outlined.Undo,
                    label = "撤销",
                    contentDescription = if (canUndo) "撤销上一步剪辑" else "撤销（暂无可撤销操作）",
                    enabled = canUndo,
                    tint = CueColors.AccentCoral,
                    onClick = onUndo
                )
                Box {
                    NlePrimaryToolButton(
                        icon = Icons.Outlined.MoreVert,
                        label = "更多",
                        contentDescription = "时间线更多操作：缩放、画幅、自动卡点",
                        onClick = { showMoreMenu = true }
                    )
                    DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                        Text(
                            text = "时间线缩放 ${NleZoomMath.zoomPercentLabel(timelineScale)}",
                            fontSize = 11.sp,
                            color = CueColors.InkSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                        DropdownMenuItem(
                            text = { Text(NleZoomMath.zoomActionLabel(-NleZoomMath.STEP)) },
                            leadingIcon = { Icon(Icons.Outlined.ZoomOut, contentDescription = null) },
                            enabled = timelineScale > NleZoomMath.MIN_SCALE + 0.001f,
                            onClick = {
                                showMoreMenu = false
                                zoomByStep(-NleZoomMath.STEP)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(NleZoomMath.zoomActionLabel(NleZoomMath.STEP)) },
                            leadingIcon = { Icon(Icons.Outlined.ZoomIn, contentDescription = null) },
                            enabled = timelineScale < NleZoomMath.MAX_SCALE - 0.001f,
                            onClick = {
                                showMoreMenu = false
                                zoomByStep(NleZoomMath.STEP)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("重置缩放（100%）") },
                            leadingIcon = { Icon(Icons.Outlined.RestartAlt, contentDescription = null) },
                            enabled = kotlin.math.abs(timelineScale - 1f) > 0.001f,
                            onClick = {
                                showMoreMenu = false
                                resetZoom()
                            }
                        )
                        HorizontalDivider()
                        val nextAspectInMenu = remember(aspectRatio) {
                            val all = ExportAspectRatio.entries
                            all[(all.indexOf(aspectRatio) + 1) % all.size]
                        }
                        DropdownMenuItem(
                            text = { Text("画幅：${aspectRatio.displayName} → ${nextAspectInMenu.displayName}") },
                            leadingIcon = { Icon(Icons.Outlined.AspectRatio, contentDescription = null) },
                            onClick = {
                                showMoreMenu = false
                                onChangeAspectRatio(nextAspectInMenu)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("自动卡点对齐节拍") },
                            leadingIcon = { Icon(Icons.Outlined.GraphicEq, contentDescription = null) },
                            onClick = {
                                showMoreMenu = false
                                onAutoBeatSnap()
                            }
                        )
                    }
                }
            }
            val compactToolbar = NleToolbarLayout.compact(viewportWidthDp.value, screenHeightDp.toFloat())
            if (NleToolbarLayout.showSecondaryRow(compactToolbar)) {
                Spacer(Modifier.height(4.dp))
                val nextAspect = remember(aspectRatio) {
                    val all = ExportAspectRatio.entries
                    all[(all.indexOf(aspectRatio) + 1) % all.size]
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StudioPill(
                        onClick = { zoomByStep(-NleZoomMath.STEP) },
                        containerColor = CueColors.SurfaceMuted,
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp,
                        cornerRadius = 8.dp,
                        minTouchTarget = true,
                        enabled = timelineScale > NleZoomMath.MIN_SCALE + 0.001f
                    ) {
                        Icon(Icons.Outlined.ZoomOut, contentDescription = null, tint = CueColors.InkPrimary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("缩小", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
                    }
                    StudioPill(
                        onClick = { zoomByStep(NleZoomMath.STEP) },
                        containerColor = CueColors.SurfaceMuted,
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp,
                        cornerRadius = 8.dp,
                        minTouchTarget = true,
                        enabled = timelineScale < NleZoomMath.MAX_SCALE - 0.001f
                    ) {
                        Icon(Icons.Outlined.ZoomIn, contentDescription = null, tint = CueColors.InkPrimary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("放大", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary, maxLines = 1, softWrap = false)
                    }
                    Text(
                        text = NleZoomMath.zoomPercentLabel(timelineScale),
                        fontSize = 10.sp,
                        color = CueColors.InkSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                    StudioPill(
                        onClick = { onChangeAspectRatio(nextAspect) },
                        containerColor = CueColors.AccentBlueSoft,
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp,
                        cornerRadius = 8.dp,
                        minTouchTarget = true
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
                    StudioPill(
                        onClick = onAutoBeatSnap,
                        containerColor = CueColors.TintMintSoft,
                        horizontalPadding = 8.dp,
                        verticalPadding = 4.dp,
                        cornerRadius = 8.dp,
                        minTouchTarget = true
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
            // 2. 多轨可横向滚动时间轴画布（含标尺、主视频轨、字幕轨、音频波形+鼓点轨、动效轨 + 实时播放头）
            //    轨道容器自身处理双指缩放（以手指中点对应时间为锚），单指横向拖动交给 horizontalScroll，
            //    纵向拖动不被消费、交给外层列表滚动；两者按方向锁定互不抢占。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(safeTotalMs) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            userPointerActive = true
                            var pinching = false
                            var anchorTimeMs = 0L
                            var anchorViewportX = 0f
                            var gestureScale = latestTimelineScale
                            try {
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2) {
                                        val zoomChange = event.calculateZoom()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        if (!pinching) {
                                            pinching = true
                                            isPinching = true
                                            gestureScale = latestTimelineScale
                                            anchorViewportX = centroid.x
                                            anchorTimeMs = NleZoomMath.timeAtViewportX(
                                                viewportX = centroid.x,
                                                scrollX = hScroll.value,
                                                contentWidthPx = latestTotalWidthPx,
                                                totalDurationMs = latestSafeTotalMs
                                            )
                                        } else {
                                            anchorViewportX = centroid.x
                                        }
                                        if (zoomChange.isFinite() && zoomChange != 1f) {
                                            val nextScale = NleZoomMath.pinchScale(gestureScale, zoomChange)
                                            if (nextScale != gestureScale) {
                                                gestureScale = nextScale
                                                zoomSeqState.intValue += 1
                                                pendingZoomAnchor = ZoomAnchorRequest(
                                                    anchorTimeMs = anchorTimeMs,
                                                    anchorViewportX = anchorViewportX,
                                                    scale = nextScale,
                                                    seq = zoomSeqState.intValue
                                                )
                                                latestOnScaleChange(nextScale)
                                            }
                                            event.changes.forEach { if (it.pressed) it.consume() }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            } finally {
                                userPointerActive = false
                                isPinching = false
                            }
                        }
                    }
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
                            // A. 可点击/拖拽的刻度标尺（标签与末端总时长由 NleTimelineFormat 统一生成，与预览同一舍入规则）
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(rulerTrackH)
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
                                    val total = safeTotalMs.toFloat().coerceAtLeast(1f)
                                    val secCount = NleTimelineFormat.wholeSecondTickCount(safeTotalMs)
                                    for (s in 0..secCount) {
                                        val x = (s * 1000f / total) * size.width
                                        val major = s % 2 == 0
                                        drawLine(
                                            color = Color(0xFF9CA3AF),
                                            start = Offset(x, if (major) 5f else 11f),
                                            end = Offset(x, size.height),
                                            strokeWidth = if (major) 2f else 1f
                                        )
                                    }
                                }
                                val ticks = remember(safeTotalMs, computedWidthDp, pxPerSec) {
                                    NleTimelineFormat.rulerTicks(safeTotalMs, pxPerSec.value)
                                }
                                ticks.forEach { tick ->
                                    val xDp = if (tick.isEnd) {
                                        (computedWidthDp - 40.dp).coerceAtLeast(0.dp)
                                    } else {
                                        computedWidthDp * tick.fraction + 2.dp
                                    }
                                    Text(
                                        text = tick.label,
                                        fontSize = 8.sp,
                                        fontWeight = if (tick.isEnd) FontWeight.Bold else FontWeight.Normal,
                                        color = if (tick.isEnd) CueColors.InkSecondary else CueColors.InkMuted,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.offset(x = xDp)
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
                                    // 只有选中片段才突出描边（2dp 主题蓝）；正在播放但未选中仅保留细描边，不再整屏红框
                                    val videoEmphasis = NleTrackPresentation.emphasis(isSelected, isActive)
                                    val prominentOutline = NleTrackPresentation.usesProminentOutline(NleLane.VIDEO, videoEmphasis)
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
                                                width = if (prominentOutline) 2.dp else 1.dp,
                                                color = if (prominentOutline) CueColors.AccentBlue else CueColors.BorderHairline,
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
                                                text = NleTimelineFormat.formatSeconds(seg.playbackDurationMs),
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

                            // C. 轨道 2：双语字幕轨（仅选中片段浅底强调，不描边；空字幕格给「+ 字幕」轻量入口）
                            val subtitleCells = segments.map { seg ->
                                val cues = subtitleCues.filter { it.clipId == seg.clip.id }
                                val previewText = cues.firstOrNull()?.textZh?.ifBlank { cues.firstOrNull()?.textEn.orEmpty() }
                                    ?: seg.clip.subtitleDraft.ifBlank { seg.clip.voiceNote }
                                SubtitleLaneCell(seg = seg, cueCount = cues.size, previewText = previewText)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(subtitleTrackH)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight()
                                ) {
                                    subtitleCells.forEachIndexed { idx, cell ->
                                        val seg = cell.seg
                                        val widthDp = computedWidthDp * (seg.playbackDurationMs.toFloat() / safeTotalMs.toFloat())
                                        val isSelected = seg.clip.id == selectedClip?.id
                                        val laneEmphasis = NleTrackPresentation.emphasis(isSelected, idx == activeSegIndex)
                                        val isEmptyCell = NleTrackPresentation.subtitleCellIsEmpty(cell.previewText)
                                        val cellLabel = NleTrackPresentation.subtitleCellLabel(
                                            cueCount = cell.cueCount,
                                            previewText = cell.previewText,
                                            entryCell = idx == 0
                                        )
                                        val cellBg = when {
                                            NleTrackPresentation.usesSelectedTint(NleLane.SUBTITLE, laneEmphasis) -> CueColors.AccentBlue.copy(alpha = 0.16f)
                                            NleTrackPresentation.usesPlayingTint(laneEmphasis) -> CueColors.AccentCoral.copy(alpha = 0.12f)
                                            !isEmptyCell -> CueColors.AccentBlueSoft
                                            else -> CueColors.SurfaceMuted
                                        }
                                        Box(
                                            modifier = Modifier
                                                .width(widthDp.coerceAtLeast(28.dp))
                                                .fillMaxHeight()
                                                .padding(horizontal = 1.dp)
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(cellBg)
                                                .semantics {
                                                    contentDescription = if (isEmptyCell) {
                                                        "为第 ${idx + 1} 段添加字幕"
                                                    } else {
                                                        "编辑第 ${idx + 1} 段字幕：$cellLabel"
                                                    }
                                                }
                                                .clickable(
                                                    role = Role.Button,
                                                    onClickLabel = if (isEmptyCell) "添加字幕" else "编辑字幕"
                                                ) {
                                                    onSelectClip(seg.clip.id)
                                                    onEditSubtitle(seg.clip)
                                                }
                                                .padding(horizontal = 4.dp),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            if (isSelected) {
                                                Box(
                                                    modifier = Modifier
                                                        .align(Alignment.CenterStart)
                                                        .width(2.dp)
                                                        .fillMaxHeight()
                                                        .background(CueColors.AccentBlue)
                                                )
                                            }
                                            Text(
                                                text = cellLabel,
                                                fontSize = 8.sp,
                                                color = if (!isEmptyCell || isSelected) CueColors.AccentBlue else CueColors.AccentBlue.copy(alpha = 0.72f),
                                                fontWeight = if (isEmptyCell) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = if (isSelected) Modifier.padding(start = 4.dp) else Modifier
                                            )
                                        }
                                    }
                                }
                                // 空字幕轨：首格已直接展示「+ 添加字幕」轻量入口（整轨为空时同样如此），
                                // 点按任意空字幕格即打开该片段的字幕编辑；不额外叠加遮挡字幕文本的浮层。
                            }

                            // D. 轨道 3：音频波形 + BGM 节拍 + 音效标记（标题条与波形区分层；仅选中片段浅底强调，不描边）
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
                            val bgmLabel = when {
                                customBgmName.isNotBlank() -> "$customBgmName (${customBgmBpm}BPM)"
                                bgmTrack != BgmTrack.NONE -> bgmTrack.displayName
                                else -> "原声波形轨"
                            }
                            val audioLayout = remember(audioTrackH, isExpandedLayout) {
                                NleTrackPresentation.audioLaneLayout(audioTrackH.value, isExpandedLayout)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(audioTrackH)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(CueColors.TintMintSoft)
                            ) {
                                // 波形区：位于标题条下方，不与标题文字重叠
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = audioLayout.waveTopDp.dp)
                                        .height(audioLayout.waveHeightDp.dp)
                                ) {
                                    segments.forEachIndexed { idx, seg ->
                                        val widthDp = computedWidthDp * (seg.playbackDurationMs.toFloat() / safeTotalMs.toFloat())
                                        val bars = remember(seg.clip.waveformJson) {
                                            AudioBeatDetector.decodeFloatListJson(seg.clip.waveformJson)
                                                .ifEmpty { List(16) { 0.25f } }
                                        }
                                        val clipSfx = sfxEvents.filter { it.clipId == seg.clip.id }
                                        val isSelected = seg.clip.id == selectedClip?.id
                                        val laneEmphasis = NleTrackPresentation.emphasis(isSelected, idx == activeSegIndex)
                                        Box(
                                            modifier = Modifier
                                                .width(widthDp.coerceAtLeast(28.dp))
                                                .fillMaxHeight()
                                                .padding(horizontal = 1.dp)
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(
                                                    when {
                                                        NleTrackPresentation.usesSelectedTint(NleLane.AUDIO, laneEmphasis) -> CueColors.AccentBlue.copy(alpha = 0.14f)
                                                        NleTrackPresentation.usesPlayingTint(laneEmphasis) -> CueColors.AccentCoral.copy(alpha = 0.12f)
                                                        else -> Color.Transparent
                                                    }
                                                )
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
                                                        .offset(x = widthDp * frac, y = 1.dp)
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
                                // BGM 鼓点卡点竖线：只画在波形区，不穿过标题条
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = audioLayout.waveTopDp.dp)
                                        .height(audioLayout.waveHeightDp.dp)
                                ) {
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
                                // 标题条：独立置顶一层（不透明底），标题与波形分层显示
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .fillMaxWidth()
                                        .height(audioLayout.titleHeightDp.dp)
                                        .clipToBounds()
                                        .background(CueColors.TintMintSoft)
                                        .padding(horizontal = 5.dp)
                                ) {
                                    if (customBgmName.isNotBlank() || bgmTrack != BgmTrack.NONE) {
                                        Icon(
                                            imageVector = CueLineIcons.MusicNote,
                                            contentDescription = null,
                                            tint = CueColors.AccentEmerald,
                                            modifier = Modifier.size(9.dp)
                                        )
                                        Spacer(Modifier.width(3.dp))
                                    }
                                    Text(
                                        text = bgmLabel,
                                        fontSize = 8.sp,
                                        lineHeight = 10.sp,
                                        color = CueColors.AccentEmerald,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            // E. 轨道 4：矢量动效贴纸轨（仅选中片段浅底强调，不描边）
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(motionTrackH)
                            ) {
                                segments.forEachIndexed { idx, seg ->
                                    val widthDp = computedWidthDp * (seg.playbackDurationMs.toFloat() / safeTotalMs.toFloat())
                                    val clipMotions = motionOverlays.filter { it.clipId == seg.clip.id }
                                    val isSelected = seg.clip.id == selectedClip?.id
                                    val laneEmphasis = NleTrackPresentation.emphasis(isSelected, idx == activeSegIndex)
                                    val cellBg = when {
                                        NleTrackPresentation.usesSelectedTint(NleLane.MOTION, laneEmphasis) -> CueColors.AccentBlue.copy(alpha = 0.16f)
                                        NleTrackPresentation.usesPlayingTint(laneEmphasis) -> CueColors.AccentCoral.copy(alpha = 0.12f)
                                        clipMotions.isNotEmpty() -> CueColors.TintLavenderSoft
                                        else -> CueColors.SurfaceMuted
                                    }
                                    Box(
                                        modifier = Modifier
                                            .width(widthDp.coerceAtLeast(28.dp))
                                            .fillMaxHeight()
                                            .padding(horizontal = 1.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(cellBg)
                                            .clickable {
                                                onSelectClip(seg.clip.id)
                                                selectTool(NleInspectorTool.ADD_EFFECT)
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

        // 3. 剪映式底部上下文工具栏（针对当前选中片段）
        // P04：单行工具在窄屏只能露出一部分，右/左边缘给出淡出 + 箭头提示并可点按翻页，避免用户猜测可以横滑。
        if (selectedClip != null) {
            Spacer(modifier = Modifier.height(10.dp))
            val dockScroll = rememberScrollState()
            val dockScope = rememberCoroutineScope()
            Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "片段工具栏：左右滑动查看更多工具" }
                    .horizontalScroll(dockScroll),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                NleDockButton(
                    icon = Icons.Outlined.Tune,
                    label = "区间",
                    active = activeTool == NleInspectorTool.TRIM,
                    onClick = { selectTool(if (activeTool == NleInspectorTool.TRIM) NleInspectorTool.NONE else NleInspectorTool.TRIM) }
                )
                NleDockButton(
                    icon = Icons.Outlined.Speed,
                    label = "${selectedClip.speed}x",
                    active = activeTool == NleInspectorTool.SPEED || kotlin.math.abs(selectedClip.speed - 1f) > 0.05f,
                    onClick = { selectTool(if (activeTool == NleInspectorTool.SPEED) NleInspectorTool.NONE else NleInspectorTool.SPEED) }
                )
                NleDockButton(
                    icon = if (selectedClip.volumeGain <= 0.02f) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                    label = if (selectedClip.volumeGain <= 0.02f) "静音" else "音量",
                    active = activeTool == NleInspectorTool.VOLUME,
                    onClick = { selectTool(if (activeTool == NleInspectorTool.VOLUME) NleInspectorTool.NONE else NleInspectorTool.VOLUME) }
                )
                NleDockButton(
                    icon = Icons.Outlined.SwapHoriz,
                    label = ClipTransition.fromNameSafe(selectedClip.transitionType).displayName,
                    active = activeTool == NleInspectorTool.TRANSITION,
                    onClick = { selectTool(if (activeTool == NleInspectorTool.TRANSITION) NleInspectorTool.NONE else NleInspectorTool.TRANSITION) }
                )
                NleDockButton(
                    icon = Icons.Outlined.AutoAwesome,
                    label = "贴纸音效",
                    active = activeTool == NleInspectorTool.ADD_EFFECT,
                    onClick = { selectTool(if (activeTool == NleInspectorTool.ADD_EFFECT) NleInspectorTool.NONE else NleInspectorTool.ADD_EFFECT) }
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
                    onClick = { selectTool(if (activeTool == NleInspectorTool.COLOR) NleInspectorTool.NONE else NleInspectorTool.COLOR) }
                )
                NleDockButton(
                    icon = Icons.Outlined.CropRotate,
                    label = "变换",
                    active = activeTool == NleInspectorTool.TRANSFORM || selectedClip.rotationDeg != 0 || selectedClip.mirrorHorizontal || kotlin.math.abs(selectedClip.scaleZoom - 1f) > 0.01f,
                    onClick = { selectTool(if (activeTool == NleInspectorTool.TRANSFORM) NleInspectorTool.NONE else NleInspectorTool.TRANSFORM) }
                )
                NleDockButton(
                    icon = Icons.Outlined.MovieFilter,
                    label = "运镜",
                    active = activeTool == NleInspectorTool.KEN_BURNS || KenBurnsMode.fromNameSafe(selectedClip.kenBurnsMode) != KenBurnsMode.NONE,
                    onClick = { selectTool(if (activeTool == NleInspectorTool.KEN_BURNS) NleInspectorTool.NONE else NleInspectorTool.KEN_BURNS) }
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
            if (dockScroll.canScrollBackward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .heightIn(min = CueDimens.touchTarget)
                        .width(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(CueColors.CardSurface, CueColors.CardSurface.copy(alpha = 0f))
                            )
                        )
                        .semantics { contentDescription = "向左查看更多片段工具" }
                        .clickable(role = Role.Button, onClickLabel = "向左查看更多片段工具") {
                            dockScope.launch {
                                dockScroll.animateScrollTo((dockScroll.value - 240).coerceAtLeast(0))
                            }
                        },
                    contentAlignment = Alignment.CenterStart
                ) {
                    Box(
                        modifier = Modifier
                            .padding(start = 2.dp)
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(CueColors.CardSurface)
                            .border(1.dp, CueColors.BorderHairline, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = null,
                            tint = CueColors.InkPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            if (dockScroll.canScrollForward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .heightIn(min = CueDimens.touchTarget)
                        .width(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(CueColors.CardSurface.copy(alpha = 0f), CueColors.CardSurface)
                            )
                        )
                        .semantics { contentDescription = "向右滑动查看更多片段工具" }
                        .clickable(role = Role.Button, onClickLabel = "向右滑动查看更多片段工具") {
                            dockScope.launch {
                                dockScroll.animateScrollTo((dockScroll.value + 240).coerceAtMost(dockScroll.maxValue))
                            }
                        },
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Box(
                        modifier = Modifier
                            .padding(end = 2.dp)
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(CueColors.CardSurface)
                            .border(1.dp, CueColors.BorderHairline, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                            contentDescription = null,
                            tint = CueColors.InkPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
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
}

/** 字幕轨格数据：片段 + 字幕句数 + 预览文案（空白时显示轻量「+ 字幕」入口）。 */
private data class SubtitleLaneCell(
    val seg: TimelineSegmentWindow,
    val cueCount: Int,
    val previewText: String
)

/** 主工具条按钮：图标 + 文字竖排，触控热区固定 48dp × 48dp，可读说明写入语义。 */
@Composable
private fun NlePrimaryToolButton(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    enabled: Boolean = true,
    tint: Color = CueColors.InkPrimary,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .size(CueDimens.touchTarget)
            .clip(RoundedCornerShape(10.dp))
            .semantics { this.contentDescription = contentDescription }
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick
            )
            .alpha(if (enabled) 1f else 0.38f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = tint,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** 底部上下文工具栏按钮：最小触控热区 48dp（高度），图标语义合并到按钮说明。 */
@Composable
private fun NleDockButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .heightIn(min = CueDimens.touchTarget)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) CueColors.AccentBlueSoft else CueColors.SurfaceMuted)
            .border(
                width = 1.dp,
                color = if (active) CueColors.AccentBlue else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) CueColors.AccentBlue else CueColors.InkPrimary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) CueColors.AccentBlue else CueColors.InkPrimary,
            maxLines = 1,
            softWrap = false
        )
    }
}
