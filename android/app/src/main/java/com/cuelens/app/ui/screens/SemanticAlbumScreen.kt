package com.cuelens.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AddToPhotos
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.MemoryClusterEngine
import com.cuelens.app.edge.semantic.SemanticAlbumServices
import com.cuelens.app.model.MemoryCluster
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.TimeCapsuleDraft
import com.cuelens.app.ui.components.CueEmptyState
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueLineIcons
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.PrivacyAccessConsentDialog
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.components.TimeCapsuleEntryCard
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import com.cuelens.app.util.VideoThumbnailBox
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AlbumFilter(val label: String) {
    ALL("全部"),
    HIGH_QUALITY("高质精选"),
    WITH_VOICE("含语音场记"),
    WIDE("远景"),
    MEDIUM("中景"),
    CLOSE_UP("特写")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SemanticAlbumScreen(
    allClips: List<ClipEntity>,
    allSubtitleCues: List<SubtitleCueEntity> = emptyList(),
    isImporting: Boolean,
    isTablet: Boolean = false,
    isWideTablet: Boolean = false,
    /** 端侧基础降噪(DSP)：仅影响详情试听，默认关闭。 */
    voiceEnhanceDspEnabled: Boolean = false,
    onImportFromGallery: (List<Uri>) -> Unit,
    onAttachVoiceNote: (Long, String) -> Unit,
    onImportClipToCurrentProject: (ClipEntity) -> Unit,
    onCreateDiaryFromCluster: (MemoryCluster) -> Unit = {},
    onRebuildVisualIndex: () -> Unit = {},
    /** 时间胶囊 · 回忆重温：相册页入口（与项目页共用同一份端侧聚合结果）。 */
    timeCapsules: List<TimeCapsuleDraft> = emptyList(),
    onOpenTimeCapsule: () -> Unit = {}
) {
    val context = LocalContext.current
    // 可插拔语义检索：MobileCLIP 后端启用且已缓存 512 维向量时按语义检索；否则自动回退现有 24 维特征 + 关键词/标签
    val semanticService = remember(context) { SemanticAlbumServices.service(context) }
    val semanticEngine = remember(semanticService) { semanticService.engineInfo() }
    var query by remember { mutableStateOf("") }
    var themeDiaryDraft by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(AlbumFilter.ALL) }
    var detailClip by remember { mutableStateOf<ClipEntity?>(null) }
    var similarAnchorClip by remember { mutableStateOf<ClipEntity?>(null) }
    var showGalleryConsent by remember { mutableStateOf(false) }
    val memoryClusters = remember(allClips) { MemoryClusterEngine.discoverMemoryClusters(allClips) }

    val colCount = when {
        isWideTablet -> 4
        isTablet -> 3
        else -> 2
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(6)
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportFromGallery(uris)
        }
    }

    val mediaPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        galleryLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        )
    }

    fun launchSafeGalleryImport() {
        val perms = PrivacyConsentStore.galleryRuntimePermissions()
        val needRuntimePerm = perms.any {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (PrivacyConsentStore.hasConsented(context, PrivacyAccessType.GALLERY_MEDIA) && !needRuntimePerm) {
            galleryLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
            )
        } else {
            showGalleryConsent = true
        }
    }

    if (showGalleryConsent) {
        PrivacyAccessConsentDialog(
            type = PrivacyAccessType.GALLERY_MEDIA,
            onAllow = {
                showGalleryConsent = false
                PrivacyConsentStore.recordConsent(context, PrivacyAccessType.GALLERY_MEDIA)
                val perms = PrivacyConsentStore.galleryRuntimePermissions()
                val missing = perms.filter {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }.toTypedArray()
                if (missing.isNotEmpty()) {
                    mediaPermLauncher.launch(missing)
                } else {
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                }
            },
            onDeny = { showGalleryConsent = false }
        )
    }

    val filtered = remember(allClips, query, selectedFilter, similarAnchorClip, semanticEngine) {
        val anchor = similarAnchorClip
        val base = allClips.filter { clip ->
            val shot = ShotType.fromNameSafe(clip.shotType)
            when (selectedFilter) {
                AlbumFilter.ALL -> true
                AlbumFilter.HIGH_QUALITY -> clip.sharpnessScore >= 60 && clip.stabilityScore >= 60
                AlbumFilter.WITH_VOICE -> clip.voiceNote.isNotBlank()
                AlbumFilter.WIDE -> shot == ShotType.WIDE
                AlbumFilter.MEDIUM -> shot == ShotType.MEDIUM
                AlbumFilter.CLOSE_UP -> shot == ShotType.CLOSE_UP
            }
        }
        val q = query.trim()
        when {
            // 与旧逻辑一致：找相似排除锚点、按相似度降序；MobileCLIP 与 24 维回退由服务内部路由
            anchor != null -> semanticService.similarClips(anchor, base).map { it.first }
            // 与旧逻辑一致：关键词/标签/语义打分 ≥ 0.28 后按得分降序
            q.isNotEmpty() -> semanticService.search(q, base).map { it.first }
            else -> base
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(colCount),
        modifier = Modifier
            .fillMaxSize()
            .background(CueColors.BgCanvas)
            .statusBarsPadding()
            .padding(horizontal = if (isTablet) 24.dp else 18.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(span = { GridItemSpan(colCount) }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "视觉语义相册",
                        fontSize = CueTypography.pageTitleSize,
                        lineHeight = CueTypography.pageTitleLine,
                        fontWeight = CueTypography.titleWeight,
                        color = CueColors.InkPrimary
                    )
                    Text(
                        text = if (semanticEngine.isNeuralSemantic) {
                            "MobileCLIP 512维语义向量 · 支持以文搜画 / 找相似画面"
                        } else {
                            "24维端侧画面特征向量 · 支持无声空镜以文搜画"
                        },
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.InkSecondary
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val unindexed = allClips.count { it.visualEmbedding.isBlank() }
                    if (unindexed > 0) {
                        StudioPill(
                            onClick = onRebuildVisualIndex,
                            containerColor = CueColors.AccentBlueSoft,
                            borderColor = CueColors.AccentBlue.copy(alpha = 0.3f),
                            horizontalPadding = 12.dp,
                            verticalPadding = 0.dp,
                            cornerRadius = CueDimens.radiusMd,
                            minHeight = CueDimens.pillHeight,
                            minTouchTarget = true
                        ) {
                            Text("索引($unindexed)", fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.AccentBlue)
                        }
                    }
                    StudioPill(
                    onClick = { launchSafeGalleryImport() },
                    containerColor = CueColors.InkPrimary,
                    horizontalPadding = 14.dp,
                    verticalPadding = 0.dp,
                    cornerRadius = CueDimens.radiusMd,
                    minHeight = CueDimens.buttonHeightCompact,
                    minTouchTarget = true
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isImporting) {
                            CircularProgressIndicator(modifier = Modifier.size(CueDimens.iconSizeSm), strokeWidth = 2.dp, color = CueColors.OnInkPrimary)
                        } else {
                            Icon(
                                Icons.Outlined.AddPhotoAlternate,
                                contentDescription = "导入图/视频",
                                tint = CueColors.OnInkPrimary,
                                modifier = Modifier.size(CueDimens.iconSizeSm)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isImporting) "导入中" else "+ 图/视频",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.OnInkPrimary
                        )
                    }
                }
                }
            }
        }

        item(span = { GridItemSpan(colCount) }) {
            CueStatusBanner(
                title = "语义检索引擎 · ${semanticEngine.engineTag}",
                message = semanticEngine.statusText,
                status = if (semanticEngine.isNeuralSemantic) CueStatus.SUCCESS else CueStatus.INFO
            )
        }

        item(span = { GridItemSpan(colCount) }) {
            TimeCapsuleEntryCard(
                capsules = timeCapsules,
                onClick = onOpenTimeCapsule,
                compact = true
            )
        }

        if (similarAnchorClip != null) {
            item(span = { GridItemSpan(colCount) }) {
                StudioPill(
                    onClick = { similarAnchorClip = null },
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = CueColors.AccentBlueSoft,
                    borderColor = CueColors.AccentBlue.copy(alpha = 0.3f),
                    horizontalPadding = 14.dp,
                    verticalPadding = 0.dp,
                    cornerRadius = CueDimens.radiusMd,
                    minHeight = CueDimens.pillHeight,
                    minTouchTarget = true
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = CueLineIcons.AiTune,
                            contentDescription = null,
                            tint = CueColors.AccentBlue,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (semanticEngine.isNeuralSemantic) "正在按 MobileCLIP 语义向量找相似画面（点击退出）"
                            else "正在按画面相似度排序（点击退出）",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.AccentBlue,
                            fontWeight = CueTypography.emphasisWeight
                        )
                    }
                }
            }
        }

        item(span = { GridItemSpan(colCount) }) {
            CueTextField(
                value = query,
                onValueChange = {
                    query = it
                    if (it.isNotBlank()) similarAnchorClip = null
                },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = CueColors.InkSecondary, modifier = Modifier.size(CueDimens.iconSizeMd)) },
                placeholder = "以文搜画面/口述：第一次登台 / 咖啡 / 夜景 / 日落",
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (memoryClusters.isNotEmpty() || allClips.size >= 2) {
            item(span = { GridItemSpan(colCount) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "AI 记忆线索 · 主题影像日记",
                        fontSize = CueTypography.cardTitleSize,
                        lineHeight = CueTypography.cardTitleLine,
                        fontWeight = CueTypography.titleWeight,
                        color = CueColors.InkPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CueTextField(
                            value = themeDiaryDraft,
                            onValueChange = { themeDiaryDraft = it },
                            placeholder = "输入主题如：大学里的第一次 / 这一年的日落",
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        CuePrimaryButton(
                            text = "生成日记",
                            onClick = {
                                val cluster = MemoryClusterEngine.buildCustomThemeDiary(themeDiaryDraft, allClips)
                                if (cluster != null) {
                                    onCreateDiaryFromCluster(cluster)
                                    themeDiaryDraft = ""
                                }
                            },
                            enabled = themeDiaryDraft.isNotBlank() && allClips.isNotEmpty()
                        )
                    }
                    if (memoryClusters.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(memoryClusters, key = { it.id }) { cluster ->
                                StudioCard(
                                    modifier = Modifier.width(210.dp),
                                    cornerRadius = CueDimens.radiusLg,
                                    containerColor = CueColors.SurfaceSubtle,
                                    contentPadding = CueDimens.spaceMd,
                                    onClick = { onCreateDiaryFromCluster(cluster) }
                                ) {
                                    Text(cluster.title, fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(cluster.tagSummary, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.AccentBlue, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text("${cluster.dateRangeLabel} · 一键生成回顾 →", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }

        item(span = { GridItemSpan(colCount) }) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(AlbumFilter.entries, key = { it.name }) { filter ->
                    val active = selectedFilter == filter
                    StudioPill(
                        onClick = { selectedFilter = filter },
                        containerColor = if (active) CueColors.InkPrimary else CueColors.CardSurface,
                        borderColor = if (active) null else CueColors.BorderHairline,
                        horizontalPadding = 14.dp,
                        verticalPadding = 0.dp,
                        cornerRadius = CueDimens.radiusMd,
                        minHeight = CueDimens.pillHeight,
                        minTouchTarget = true
                    ) {
                        Text(
                            text = filter.label,
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = if (active) CueTypography.emphasisWeight else FontWeight.Normal,
                            color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(span = { GridItemSpan(colCount) }) {
                StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 0.dp) {
                    CueEmptyState(
                        title = "未检索到匹配素材",
                        body = "现场随拍或从右上角导入已有视频，均会自动评分入库",
                        icon = Icons.Outlined.Search
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { clip ->
                val shot = ShotType.fromNameSafe(clip.shotType)
                StudioCard(
                    cornerRadius = CueDimens.radiusXl,
                    contentPadding = 8.dp,
                    onClick = { detailClip = clip }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(4f / 3f)
                            .clip(RoundedCornerShape(CueDimens.radiusMd))
                    ) {
                        VideoThumbnailBox(
                            thumbnailPath = clip.thumbnailPath,
                            modifier = Modifier.fillMaxSize(),
                            cornerRadius = CueDimens.radiusMd
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(CueColors.HudSurface)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "${clip.durationMs / 1000}s",
                                fontSize = CueTypography.tagSize,
                                lineHeight = CueTypography.tagLine,
                                color = CueColors.InkPrimary,
                                fontWeight = CueTypography.emphasisWeight
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = shot.label.substringBefore("/"),
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "清晰${clip.sharpnessScore} · 稳${clip.stabilityScore}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = clip.voiceNote.ifBlank { clip.visualTags.ifBlank { "点击查看详情与视觉标签" } },
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = if (clip.voiceNote.isNotBlank() || clip.visualTags.isNotBlank()) CueColors.InkSecondary else CueColors.InkMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (clip.mediaSourceType == "PHOTO_MOTION" || clip.isAiStylized) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (clip.isAiStylized) "AI风格化定格" else "照片动态运镜",
                            fontSize = CueTypography.tagSize,
                            lineHeight = CueTypography.tagLine,
                            color = CueColors.AccentViolet,
                            fontWeight = CueTypography.emphasisWeight
                        )
                    } else if (clip.visualTags.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = clip.visualTags.split(',').take(2).joinToString(" · "),
                            fontSize = CueTypography.tagSize,
                            lineHeight = CueTypography.tagLine,
                            color = CueColors.AccentBlue,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    detailClip?.let { clip ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var noteDraft by remember(clip.id) { mutableStateOf(clip.voiceNote) }
        val shot = ShotType.fromNameSafe(clip.shotType)
        val matchedMomentMs = remember(clip.id, query, allSubtitleCues) {
            if (query.isNotBlank()) {
                MemoryClusterEngine.estimateMatchedMomentMs(query, clip, allSubtitleCues)
            } else null
        }

        ModalBottomSheet(
            onDismissRequest = { detailClip = null },
            sheetState = sheetState,
            containerColor = CueColors.CardSurface,
            contentColor = CueColors.InkPrimary
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    VideoClipPreviewPlayer(
                        clip = clip,
                        autoPlay = true,
                        subtitleCues = allSubtitleCues,
                        voiceEnhanceDspEnabled = voiceEnhanceDspEnabled,
                        externalSeekRequest = matchedMomentMs?.let { 1 to it }
                    )
                    if (matchedMomentMs != null) {
                        CueStatusBanner(
                            message = String.format(Locale.US, "已定位到搜索匹配时刻 %.1fs，请直接播放核对", matchedMomentMs / 1000f),
                            status = CueStatus.INFO
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${shot.label} · ${clip.durationMs / 1000}s",
                            fontSize = CueTypography.sectionTitleSize,
                            lineHeight = CueTypography.sectionTitleLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = formatDateTime(clip.capturedAt),
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkSecondary
                        )
                    }

                    Text(
                        text = "端侧评分：清晰 ${clip.sharpnessScore} / 曝光 ${clip.exposureScore} / 稳 ${clip.stabilityScore}（${clip.engineTag}）",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.AccentBlue
                    )

                    if (clip.visualTags.isNotBlank()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            clip.visualTags.split(',').filter { it.isNotBlank() }.forEach { tag ->
                                CueTag(tag, status = CueStatus.INFO)
                            }
                        }
                    }

                    CueTextField(
                        value = noteDraft,
                        onValueChange = { noteDraft = it },
                        label = "口述场记 / 检索标签",
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CueSecondaryButton(
                            text = "找相似",
                            onClick = {
                                similarAnchorClip = clip
                                query = ""
                                detailClip = null
                            },
                            modifier = Modifier.weight(0.9f),
                            icon = Icons.Outlined.AutoAwesome
                        )
                        CueSecondaryButton(
                            text = "存标签",
                            onClick = {
                                onAttachVoiceNote(clip.id, noteDraft)
                                detailClip = null
                            },
                            modifier = Modifier.weight(0.9f)
                        )
                        CuePrimaryButton(
                            text = "加入粗剪",
                            onClick = {
                                if (noteDraft.trim() != clip.voiceNote) {
                                    onAttachVoiceNote(clip.id, noteDraft)
                                }
                                onImportClipToCurrentProject(clip.copy(voiceNote = noteDraft.trim()))
                                detailClip = null
                            },
                            modifier = Modifier.weight(1.2f),
                            icon = Icons.Outlined.AddToPhotos
                        )
                    }
                }
            }
        }
    }
}

private val albumDateFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
}

private fun formatDateTime(ts: Long): String =
    albumDateFormatter.get()!!.format(Date(ts))
