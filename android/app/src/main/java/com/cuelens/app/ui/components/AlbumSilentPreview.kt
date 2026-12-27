package com.cuelens.app.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ShotType
import com.cuelens.app.ui.screens.AlbumSilentPreviewLogic
import com.cuelens.app.ui.screens.AlbumSilentPreviewState
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.util.VideoThumbnailBox
import java.io.File

/**
 * 相册缩略图容器（任务卡 03）：
 * - 长按缩略图：达到长按阈值后进入无声预览（ExoPlayer 静音循环播放），松开 / 取消立即停止并释放播放器；
 * - 轻点缩略图：打开原有素材详情（详情数据与操作不变）；
 * - 无障碍替代操作：缩略图语义提供自定义操作「无声预览 3 秒」，无需持续按住，3 秒后自动停止；
 * - 预览中左上角常显状态条「无声预览 · 松开停止」/「无声预览 3 秒」并带读屏说明。
 * - [stateLabel]（R15）：相册卡片的入剪状态（如「已入剪」）合并进缩略图读屏说明，避免视觉角标与读屏重复播报。
 */
@Composable
fun AlbumSilentThumbnail(
    clip: ClipEntity,
    previewState: AlbumSilentPreviewState,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    stateLabel: String? = null,
    onTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onAccessibilityPreview: () -> Unit,
    overlay: @Composable BoxScope.() -> Unit = {}
) {
    val previewing = AlbumSilentPreviewLogic.isPreviewing(previewState, clip.id)
    val file = remember(clip.filePath) { File(clip.filePath) }
    val canPreview = remember(clip.filePath) {
        AlbumSilentPreviewLogic.canSilentlyPreview(file.exists(), file.name)
    }
    val shotLabel = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType).label.substringBefore("/")
    val a11yLabel = buildString {
        append(shotLabel).append("，").append(NleTimelineFormat.formatSeconds(clip.durationMs))
        if (!stateLabel.isNullOrBlank()) append("，").append(stateLabel)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .semantics {
                contentDescription = AlbumSilentPreviewLogic.accessibilityDescription(a11yLabel, canPreview)
                if (canPreview) {
                    customActions = listOf(
                        CustomAccessibilityAction(AlbumSilentPreviewLogic.A11Y_ACTION_LABEL) {
                            onAccessibilityPreview()
                            true
                        }
                    )
                }
            }
            .pointerInput(clip.id, canPreview) {
                detectTapGestures(
                    onLongPress = { if (canPreview) onHoldStart() },
                    onPress = {
                        // 松开、手势取消或长按结束都会走到这里：只停止本次按住预览（不影响其他触发的定时预览）
                        tryAwaitRelease()
                        onHoldEnd()
                    },
                    onTap = { onTap() }
                )
            }
    ) {
        if (previewing && canPreview) {
            val context = LocalContext.current
            val exo = remember(clip.id) {
                ExoPlayer.Builder(context).build().apply {
                    volume = 0f
                    repeatMode = Player.REPEAT_MODE_ONE
                }
            }
            DisposableEffect(exo) {
                onDispose { runCatching { exo.release() } }
            }
            LaunchedEffect(exo, clip.id) {
                runCatching {
                    exo.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                    exo.prepare()
                    exo.playWhenReady = true
                }
            }
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                    }
                },
                update = { view -> view.player = exo },
                onRelease = { view -> view.player = null },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            VideoThumbnailBox(
                thumbnailPath = clip.thumbnailPath,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = cornerRadius
            )
        }
        overlay()
        if (previewing) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(CueColors.HudSurface)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .semantics {
                        contentDescription = AlbumSilentPreviewLogic.badgeAccessibilityLabel(previewState)
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.VolumeOff,
                    contentDescription = null,
                    tint = CueColors.InkPrimary,
                    modifier = Modifier.size(10.dp)
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = AlbumSilentPreviewLogic.badgeLabel(previewState),
                    fontSize = 8.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
