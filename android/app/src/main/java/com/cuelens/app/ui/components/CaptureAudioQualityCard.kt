package com.cuelens.app.ui.components

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.audioquality.CaptureAudioQualityCardState
import com.cuelens.app.audioquality.CaptureAudioQualityRequest
import com.cuelens.app.audioquality.CaptureAudioQualityStatus
import com.cuelens.app.camera.TakeReview
import com.cuelens.app.ui.theme.CueColors

/**
 * P05 收音质量提示 · 非阻塞结果卡。
 *
 * 悬浮在页面底部（不弹窗、不加遮罩、不拦截页面其他操作），展示：
 * - 提示原因与建议（静音 / 低电平 / 接近满幅 / 无音轨 / 读取失败 / 静音空镜）；
 * - 音轨信息（声道、采样率、可读取时长，及是否只分析了前 30 秒）；
 * - 建议复听区间（纯逻辑给出，最多 4 段）；
 * - 试听 / 保留 / 重拍 / 跳过，以及静音场景的「静音是有意的（空镜）」。
 *
 * 卡片只负责展示与回调，不删除原片、不自动增益、不上传；正常与过短片段不显示卡片。
 */
@Composable
fun CaptureAudioQualityCard(
    state: CaptureAudioQualityCardState,
    onAudition: (CaptureAudioQualityRequest) -> Unit,
    onKeep: (CaptureAudioQualityRequest) -> Unit,
    onRetake: (CaptureAudioQualityRequest) -> Unit,
    onSkip: (CaptureAudioQualityRequest) -> Unit,
    onMarkSilenceIntent: (CaptureAudioQualityRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    val result = state as? CaptureAudioQualityCardState.Result ?: return
    val assessment = result.assessment
    if (!assessment.shouldShowCard) return
    val request = result.request
    val accent: Color = when (assessment.status) {
        CaptureAudioQualityStatus.REVIEW -> CueColors.AccentAmberInk
        CaptureAudioQualityStatus.NO_TRACK -> CueColors.AccentAmberInk
        CaptureAudioQualityStatus.READ_FAILED -> CueColors.AccentCoralInk
        CaptureAudioQualityStatus.SILENT_INTENDED -> CueColors.AccentBlue
        else -> CueColors.AccentBlue
    }
    val tag = when (assessment.status) {
        CaptureAudioQualityStatus.NO_TRACK -> "无音轨提示"
        CaptureAudioQualityStatus.READ_FAILED -> "音轨读取失败"
        CaptureAudioQualityStatus.SILENT_INTENDED -> "静音空镜"
        else -> "收音提示"
    }
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = accent.copy(alpha = 0.45f),
        contentPadding = 12.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(accent, CircleShape)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = tag,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "仅提示 · 原片保留",
                fontSize = 10.sp,
                color = CueColors.InkMuted
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = assessment.headline,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        assessment.track?.let { track ->
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "音轨：${track.summaryText()}",
                fontSize = 11.sp,
                color = CueColors.InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (assessment.reviewRanges.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "建议复听",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkSecondary
            )
            assessment.reviewRanges.forEach { range ->
                Text(
                    text = "· ${range.label}",
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = assessment.detail,
            fontSize = 11.sp,
            color = CueColors.InkMuted,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = assessment.suggestion,
            fontSize = 11.sp,
            color = CueColors.InkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (assessment.canMarkSilenceIntent) {
            Spacer(modifier = Modifier.height(6.dp))
            StudioPill(
                onClick = { onMarkSilenceIntent(request) },
                containerColor = CueColors.SurfaceMuted,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 10.dp,
                verticalPadding = 0.dp,
                minHeight = 30.dp
            ) {
                Text(
                    text = "静音是有意的（空镜）",
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StudioPill(
                onClick = { onAudition(request) },
                containerColor = CueColors.InkPrimary,
                horizontalPadding = 12.dp,
                verticalPadding = 0.dp,
                minHeight = 36.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = "试听",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.OnInkPrimary
                )
            }
            StudioPill(
                onClick = { onKeep(request) },
                containerColor = CueColors.SurfaceMuted,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 12.dp,
                verticalPadding = 0.dp,
                minHeight = 36.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = "保留",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
            }
            StudioPill(
                onClick = { onRetake(request) },
                containerColor = CueColors.SurfaceMuted,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 12.dp,
                verticalPadding = 0.dp,
                minHeight = 36.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = "重拍",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
            }
            StudioPill(
                onClick = { onSkip(request) },
                containerColor = CueColors.SurfaceSubtle,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 12.dp,
                verticalPadding = 0.dp,
                minHeight = 36.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = "跳过",
                    fontSize = 12.sp,
                    color = CueColors.InkSecondary
                )
            }
        }
    }
}

/**
 * 结果卡 + 原声试听播放器（仅播放素材原文件；完成 / 卡片收起 / 离开页面时释放 MediaPlayer）。
 * 放在页面根部 Box 的底部对齐位置使用。
 */
@Composable
fun CaptureAudioQualityOverlay(
    state: CaptureAudioQualityCardState,
    onKeep: (CaptureAudioQualityRequest) -> Unit,
    onRetake: (CaptureAudioQualityRequest) -> Unit,
    onSkip: (CaptureAudioQualityRequest) -> Unit,
    onMarkSilenceIntent: (CaptureAudioQualityRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    val auditioner = remember { CaptureAudioAuditioner() }
    DisposableEffect(Unit) {
        onDispose { auditioner.release() }
    }
    LaunchedEffect(state) {
        if (state !is CaptureAudioQualityCardState.Result) auditioner.stop()
    }
    val result = state as? CaptureAudioQualityCardState.Result
    if (result == null || !result.assessment.shouldShowCard) return
    CaptureAudioQualityCard(
        state = state,
        onAudition = { request -> auditioner.play(request.filePath) },
        onKeep = onKeep,
        onRetake = onRetake,
        onSkip = onSkip,
        onMarkSilenceIntent = onMarkSilenceIntent,
        modifier = modifier
    )
}

/**
 * R14 停录后回顾卡（随拍页内紧凑版）：把本次拍摄的画面质量摘要与既有收音结果合并为两行短结论，
 * 提供 试听 / 保留 / 重拍 / 跳过；静音或低电平场景额外提供「静音是有意的（空镜）」。
 *
 * 只负责展示与回调：不删除原片、不自动增益、不上传；正常且无画面问题时由 [TakeReview.show] 决定不显示。
 */
@Composable
fun CaptureTakeReviewCard(
    review: TakeReview,
    playing: Boolean,
    onAudition: () -> Unit,
    onKeep: () -> Unit,
    onRetake: () -> Unit,
    onSkip: () -> Unit,
    onMarkSilenceIntent: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!review.show) return
    val accent: Color = if (review.deliberateSilence) {
        CueColors.AccentBlue
    } else {
        CueColors.AccentAmberInk
    }
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = accent.copy(alpha = 0.45f),
        contentPadding = 12.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(accent, CircleShape)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "本段回顾",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "仅提示 · 原片保留",
                fontSize = 10.sp,
                color = CueColors.InkMuted
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = review.title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = review.visualLine,
            fontSize = 12.sp,
            color = CueColors.InkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = review.audioLine,
            fontSize = 12.sp,
            color = CueColors.InkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        review.audioDetail?.let { detail ->
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = detail,
                fontSize = 10.sp,
                color = CueColors.InkMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (review.canMarkSilenceIntent) {
            Spacer(modifier = Modifier.height(6.dp))
            StudioPill(
                onClick = onMarkSilenceIntent,
                containerColor = CueColors.SurfaceMuted,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 10.dp,
                verticalPadding = 0.dp,
                minHeight = 30.dp
            ) {
                Text(
                    text = "静音是有意的（空镜）",
                    fontSize = 11.sp,
                    color = CueColors.InkSecondary
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (review.offersAudition) {
                StudioPill(
                    onClick = onAudition,
                    containerColor = CueColors.InkPrimary,
                    horizontalPadding = 12.dp,
                    verticalPadding = 0.dp,
                    minHeight = 36.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = if (playing) "停止" else "试听",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.OnInkPrimary
                    )
                }
            }
            if (review.offersKeep) {
                StudioPill(
                    onClick = onKeep,
                    containerColor = CueColors.SurfaceMuted,
                    borderColor = CueColors.BorderHairline,
                    horizontalPadding = 12.dp,
                    verticalPadding = 0.dp,
                    minHeight = 36.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = "保留",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary
                    )
                }
            }
            if (review.offersRetake) {
                StudioPill(
                    onClick = onRetake,
                    containerColor = CueColors.SurfaceMuted,
                    borderColor = CueColors.BorderHairline,
                    horizontalPadding = 12.dp,
                    verticalPadding = 0.dp,
                    minHeight = 36.dp,
                    minTouchTarget = true
                ) {
                    Text(
                        text = "重拍",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary
                    )
                }
            }
            StudioPill(
                onClick = onSkip,
                containerColor = CueColors.SurfaceSubtle,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 12.dp,
                verticalPadding = 0.dp,
                minHeight = 36.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = "跳过",
                    fontSize = 12.sp,
                    color = CueColors.InkSecondary
                )
            }
        }
    }
}

/**
 * R14 停录后回顾卡 + 原声试听（仅播放已保存素材原文件；卡片收起 / 切换素材 / 离开页面时释放播放器）。
 * 由随拍页在停录且后台收音分析完成后显示；不遮挡录制键（位于取景器底部、底部控制台之上）。
 */
@Composable
fun CaptureTakeReviewOverlay(
    state: CaptureAudioQualityCardState,
    review: TakeReview,
    onKeep: (CaptureAudioQualityRequest) -> Unit,
    onRetake: (CaptureAudioQualityRequest) -> Unit,
    onSkip: (CaptureAudioQualityRequest) -> Unit,
    onMarkSilenceIntent: (CaptureAudioQualityRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    val result = state as? CaptureAudioQualityCardState.Result ?: return
    if (!review.show) return
    val request = result.request
    val auditioner = remember { CaptureAudioAuditioner() }
    var playing by remember { mutableStateOf(false) }
    DisposableEffect(auditioner) {
        auditioner.onPlayingChanged = { playing = it }
        onDispose { auditioner.release() }
    }
    LaunchedEffect(result.token, request.clipId) {
        auditioner.stop()
        playing = false
    }
    CaptureTakeReviewCard(
        review = review,
        playing = playing,
        onAudition = {
            if (auditioner.isPlaying) auditioner.stop() else auditioner.play(request.filePath)
        },
        onKeep = { onKeep(request) },
        onRetake = { onRetake(request) },
        onSkip = { onSkip(request) },
        onMarkSilenceIntent = { onMarkSilenceIntent(request) },
        modifier = modifier
    )
}

/** 轻量试听播放器：只读打开原片播放，失败时静默放弃（不写任何文件 / 不联网）。 */
internal class CaptureAudioAuditioner {
    private var player: MediaPlayer? = null

    /** 播放状态变化回调（主线程）：用于「试听 / 停止」按钮状态。 */
    var onPlayingChanged: ((Boolean) -> Unit)? = null

    val isPlaying: Boolean get() = player != null

    fun play(filePath: String) {
        stop()
        runCatching {
            val mp = MediaPlayer()
            player = mp
            mp.setDataSource(filePath)
            mp.setOnCompletionListener { stop() }
            mp.setOnErrorListener { _, _, _ ->
                stop()
                true
            }
            mp.setOnPreparedListener { prepared ->
                if (player === prepared) {
                    runCatching { prepared.start() }
                    onPlayingChanged?.invoke(true)
                }
            }
            mp.prepareAsync()
        }.onFailure { stop() }
    }

    fun stop() {
        val current = player
        player = null
        runCatching { current?.stop() }
        runCatching { current?.release() }
        if (current != null) onPlayingChanged?.invoke(false)
    }

    fun release() = stop()
}
