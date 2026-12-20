package com.cuelens.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cuelens.app.capsule.TimeCapsuleEngine
import com.cuelens.app.capsule.TimeCapsuleNaming
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.model.CapsuleClip
import com.cuelens.app.model.CapsuleKind
import com.cuelens.app.model.MotionType
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.model.TimeCapsuleDraft
import com.cuelens.app.model.TimeCapsuleDraftEdit
import com.cuelens.app.model.TimeCapsuleLaunchAction
import com.cuelens.app.ui.components.CueEmptyState
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueSectionHeader
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import com.cuelens.app.util.VideoThumbnailBox
import java.io.File
import java.time.ZoneId

/**
 * 「时间胶囊 · 回忆重温」全屏弹窗：自动发现 → 预览/编辑 → 生成项目草稿 → 进入剪辑台或直接导出。
 *
 * - 自动发现：复用 [TimeCapsuleEngine] 的 去年今日 / 本学期回顾 / 同店二刷 / 旅行重温 / MemoryClusterEngine 主题聚类；
 * - 自定义主题：复用 [TimeCapsuleEngine.buildCustomThemeCapsule]（内部调用 MemoryClusterEngine.buildCustomThemeDiary）；
 * - 预览：复用成片监视器 [VideoClipPreviewPlayer]，片头实时叠加当前开场标题卡；
 * - 编辑：可改成片标题 / 开场标题卡 / 副标题文案，调整片段顺序、移出或重新加入片段；
 * - 提交：[TimeCapsuleLaunchAction] 仅保存草稿 / 进入剪辑台编辑 / 直接导出成片（均复用既有工程、片段与导出管线）；
 * - 本地提醒仅以应用内入口与横幅呈现；不新增依赖、不联网、不发送系统通知；演示数据全程标注。
 */
@Composable
fun TimeCapsuleDialog(
    allClips: List<ClipEntity>,
    capsules: List<TimeCapsuleDraft>,
    demoProjectIds: Set<Long> = emptySet(),
    isInstallingCapsuleDemo: Boolean = false,
    isCreatingDraft: Boolean = false,
    message: String? = null,
    onDismissMessage: () -> Unit = {},
    onInstallCapsuleDemo: () -> Unit = {},
    onCreateCapsule: (TimeCapsuleDraftEdit, TimeCapsuleLaunchAction) -> Unit,
    onDismiss: () -> Unit
) {
    val clipById = remember(allClips) { allClips.associateBy { it.id } }
    var selectedCapsuleId by remember { mutableStateOf<String?>(null) }
    var customCapsule by remember { mutableStateOf<TimeCapsuleDraft?>(null) }

    val allCapsules = remember(capsules, customCapsule) {
        val extra = customCapsule
        if (extra == null) capsules else listOf(extra) + capsules.filter { it.id != extra.id }
    }
    val selectedCapsule = selectedCapsuleId?.let { id -> allCapsules.firstOrNull { it.id == id } }

    // 系统返回键：详情页先回列表，列表页再关闭整个时间胶囊
    BackHandler {
        if (selectedCapsule != null) {
            selectedCapsuleId = null
        } else {
            onDismiss()
        }
    }

    // 全屏覆盖层（与主界面同一窗口，共享 Edge-to-Edge 状态栏与深浅色，不额外创建 Dialog 窗口）
    val overlayInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CueColors.BgCanvas)
            // 拦截空白区域触摸，避免点击/拖动穿透到下层项目页或相册
            .clickable(
                interactionSource = overlayInteraction,
                indication = null,
                onClick = {}
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            CapsuleTopBar(
                isDetail = selectedCapsule != null,
                onBack = { selectedCapsuleId = null },
                onClose = onDismiss
            )
            if (selectedCapsule == null) {
                CapsuleOverview(
                    allClips = allClips,
                    capsules = allCapsules,
                    demoProjectIds = demoProjectIds,
                    isInstallingCapsuleDemo = isInstallingCapsuleDemo,
                    message = message,
                    onDismissMessage = onDismissMessage,
                    onInstallCapsuleDemo = onInstallCapsuleDemo,
                    onSelectCapsule = { draft ->
                        // 自定义主题胶囊不在自动发现列表中：选中时先登记，保证 allCapsules 能解析到详情
                        if (capsules.none { it.id == draft.id }) {
                            customCapsule = draft
                        }
                        selectedCapsuleId = draft.id
                    },
                    modifier = Modifier.weight(1f)
                )
            } else {
                CapsuleDetailEditor(
                    capsule = selectedCapsule,
                    clipById = clipById,
                    isCreatingDraft = isCreatingDraft,
                    onCreateCapsule = onCreateCapsule,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun CapsuleTopBar(
    isDetail: Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isDetail) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回胶囊列表",
                    tint = CueColors.InkPrimary
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "时间胶囊 · 回忆重温",
                fontSize = CueTypography.dialogTitleSize,
                lineHeight = CueTypography.dialogTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Text(
                text = if (isDetail) "预览与编辑 · 确认后进入剪辑台或直接导出" else "主题 / 时段自动回顾成片 · 端侧离线聚合",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onClose) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "关闭时间胶囊",
                tint = CueColors.InkPrimary
            )
        }
    }
}

@Composable
private fun CapsuleOverview(
    allClips: List<ClipEntity>,
    capsules: List<TimeCapsuleDraft>,
    demoProjectIds: Set<Long>,
    isInstallingCapsuleDemo: Boolean,
    message: String?,
    onDismissMessage: () -> Unit,
    onInstallCapsuleDemo: () -> Unit,
    onSelectCapsule: (TimeCapsuleDraft) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipById = remember(allClips) { allClips.associateBy { it.id } }
    val reminder = remember(capsules) { TimeCapsuleEngine.buildReminder(capsules) }
    val highlightCapsule = reminder?.highlightCapsuleId?.let { id -> capsules.firstOrNull { it.id == id } }
    val missingCoreKinds = remember(capsules) {
        listOf(CapsuleKind.ON_THIS_DAY, CapsuleKind.SAME_PLACE_REVISIT, CapsuleKind.TRIP_REVISIT)
            .filter { kind -> capsules.none { it.kind == kind } }
    }
    var themeDraft by remember { mutableStateOf("") }
    var themeError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (message != null) {
            CueStatusBanner(
                message = message,
                status = if (message.contains("失败")) CueStatus.ERROR else CueStatus.SUCCESS,
                actionLabel = "知道了",
                onAction = onDismissMessage
            )
        }

        if (reminder != null) {
            CueStatusBanner(
                title = reminder.title.removePrefix("时间胶囊 · ") + "（应用内提醒）",
                message = reminder.body.removePrefix("本地提醒（应用内）："),
                status = if (reminder.hasOnThisDay) CueStatus.SUCCESS else CueStatus.INFO,
                actionLabel = if (highlightCapsule != null) "去重温" else null,
                onAction = highlightCapsule?.let { target -> { onSelectCapsule(target) } }
            )
        }

        CueStatusBanner(
            title = "端侧离线 · 无 Key 可用",
            message = "只在本机按拍摄时间、主题聚类、口述线索与高画质片段聚合；本地提醒仅以应用内入口 / 横幅呈现，不发送系统通知、不新增依赖或后台任务。",
            status = CueStatus.INFO
        )

        // 自定义主题胶囊（主题日记）
        StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 14.dp) {
            Text(
                text = "自定义主题胶囊 · 主题日记",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "复用 MemoryClusterEngine 主题日记：输入「大学里的第一次」「这一年的日落」等主题，检索口述 / 标签相关素材并生成可编辑胶囊。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CueTextField(
                    value = themeDraft,
                    onValueChange = {
                        themeDraft = it
                        themeError = null
                    },
                    placeholder = "输入主题：咖啡 / 第一次登台",
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                CuePrimaryButton(
                    text = "生成胶囊",
                    onClick = {
                        val draft = TimeCapsuleEngine.buildCustomThemeCapsule(
                            themeQuery = themeDraft,
                            allClips = allClips,
                            zone = ZoneId.systemDefault(),
                            demoProjectIds = demoProjectIds
                        )
                        if (draft == null) {
                            themeError = "未找到与「${themeDraft.trim().take(14)}」相关的素材；请换一个关键词，或先拍摄 / 导入素材。"
                        } else {
                            themeDraft = ""
                            themeError = null
                            onSelectCapsule(draft)
                        }
                    },
                    enabled = themeDraft.isNotBlank() && allClips.isNotEmpty(),
                    modifier = Modifier.widthIn(min = 96.dp)
                )
            }
            if (themeError != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = themeError!!,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.AccentCoralInk
                )
            }
            if (allClips.isEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "本机暂无素材：可先拍摄 / 导入，或点击下方载入演示时间胶囊素材。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        }

        // 演示时间胶囊素材加载（仅在缺少去年今日 / 同店二刷 / 旅行重温时出现）
        if (missingCoreKinds.isNotEmpty()) {
            StudioCard(
                cornerRadius = CueDimens.radiusXl,
                containerColor = CueColors.TintLavenderSoft,
                borderColor = CueColors.AccentViolet.copy(alpha = 0.3f),
                contentPadding = 14.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "一键体验 · 演示时间胶囊素材",
                        fontSize = CueTypography.cardTitleSize,
                        lineHeight = CueTypography.cardTitleLine,
                        fontWeight = CueTypography.titleWeight,
                        color = CueColors.InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    CueTag(text = "演示数据", status = CueStatus.DEMO)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "程序生成 · 非真实拍摄 · 全部片段带演示数据标注。复用已生成的演示视频，补充去年今日 / 同店二刷 / 旅行重温 / 本学期样本；当前缺少：${missingCoreKinds.joinToString("、") { it.label }}。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    if (isInstallingCapsuleDemo) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = CueColors.AccentViolet
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "载入中",
                                fontSize = CueTypography.captionSize,
                                lineHeight = CueTypography.captionLine,
                                fontWeight = CueTypography.emphasisWeight,
                                color = CueColors.AccentViolet
                            )
                        }
                    } else {
                        CueTonalButton(
                            text = "载入演示素材",
                            onClick = onInstallCapsuleDemo,
                            status = CueStatus.INFO,
                            icon = Icons.Outlined.AutoAwesome
                        )
                    }
                }
            }
        }

        CueSectionHeader(title = "自动发现的回忆胶囊 (${capsules.size})")

        if (capsules.isEmpty()) {
            StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 0.dp) {
                CueEmptyState(
                    title = "暂无可聚合的历史素材",
                    body = "至少拍摄或导入 1 段素材，或载入上方演示时间胶囊素材；集齐条件后会自动出现 去年今日 / 本学期回顾 / 同店二刷 / 旅行重温。",
                    icon = Icons.Outlined.AutoAwesome
                )
            }
        } else {
            capsules.forEach { draft ->
                CapsuleCard(
                    draft = draft,
                    clipById = clipById,
                    onClick = { onSelectCapsule(draft) }
                )
            }
        }

        // 规则透明说明
        Text(
            text = "自动发现规则（确定性端侧启发式）",
            fontSize = CueTypography.cardTitleSize,
            lineHeight = CueTypography.cardTitleLine,
            fontWeight = CueTypography.titleWeight,
            color = CueColors.InkPrimary
        )
        StudioCard(
            cornerRadius = CueDimens.radiusXl,
            containerColor = CueColors.SurfaceSubtle,
            contentPadding = 14.dp
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CapsuleKind.entries.forEach { kind ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Text(
                            text = kind.label,
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkPrimary,
                            modifier = Modifier.width(76.dp)
                        )
                        Text(
                            text = kind.ruleHint,
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "聚合不足的类型不会生成空草稿；片段顺序按原始拍摄时间排列（同店二刷按到访先后），高画质与含口述线索的片段优先入选。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        }
    }
}

@Composable
private fun capsuleKindStatus(kind: CapsuleKind): CueStatus = when (kind) {
    CapsuleKind.ON_THIS_DAY -> CueStatus.WARNING
    CapsuleKind.SEMESTER_REVIEW -> CueStatus.INFO
    CapsuleKind.SAME_PLACE_REVISIT -> CueStatus.SUCCESS
    CapsuleKind.TRIP_REVISIT -> CueStatus.SUCCESS
    CapsuleKind.THEME_CLUSTER -> CueStatus.INFO
    CapsuleKind.THEME_QUERY -> CueStatus.INFO
    CapsuleKind.HIGHLIGHT_REEL -> CueStatus.NEUTRAL
}

@Composable
private fun CapsuleCard(
    draft: TimeCapsuleDraft,
    clipById: Map<Long, ClipEntity>,
    onClick: () -> Unit
) {
    val coverPath = draft.clips
        .firstOrNull { meta -> clipById[meta.clipId]?.thumbnailPath?.isNotBlank() == true }
        ?.let { meta -> clipById[meta.clipId]?.thumbnailPath }
        .orEmpty()
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusXl,
        contentPadding = 12.dp,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VideoThumbnailBox(
                thumbnailPath = coverPath,
                modifier = Modifier.size(width = 104.dp, height = 74.dp),
                cornerRadius = CueDimens.radiusMd
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CueTag(text = draft.kind.label, status = capsuleKindStatus(draft.kind))
                    if (draft.isDemo) {
                        CueTag(
                            text = if (draft.demoClipCount == draft.clips.size) "演示数据" else "含演示数据",
                            status = CueStatus.DEMO
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "${draft.clips.size} 段 · ${TimeCapsuleNaming.formatDuration(draft.totalDurationMs)}",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary,
                        maxLines = 1
                    )
                }
                Text(
                    text = draft.title,
                    fontSize = CueTypography.sectionTitleSize,
                    lineHeight = CueTypography.sectionTitleLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = draft.subtitle,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = draft.dateRangeLabel,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "点击预览 / 编辑 →",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = CueTypography.emphasisWeight,
                        color = CueColors.AccentBlue,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CapsuleDetailEditor(
    capsule: TimeCapsuleDraft,
    clipById: Map<Long, ClipEntity>,
    isCreatingDraft: Boolean,
    onCreateCapsule: (TimeCapsuleDraftEdit, TimeCapsuleLaunchAction) -> Unit,
    modifier: Modifier = Modifier
) {
    var titleDraft by remember(capsule.id) { mutableStateOf(capsule.title) }
    var openingTitleDraft by remember(capsule.id) { mutableStateOf(capsule.openingTitleDefault) }
    var openingSubtitleDraft by remember(capsule.id) { mutableStateOf(capsule.openingSubtitleDefault) }
    var includedIds by remember(capsule.id) { mutableStateOf(capsule.clips.map { it.clipId }) }

    val metaById = remember(capsule) { capsule.clips.associateBy { it.clipId } }
    val orderedIncluded = includedIds.mapNotNull { metaById[it] }
    val excluded = capsule.clips.filter { it.clipId !in includedIds }
    val previewEdit = remember(capsule.id, titleDraft, openingTitleDraft, openingSubtitleDraft, includedIds) {
        TimeCapsuleEngine.buildEdit(capsule, titleDraft, openingTitleDraft, openingSubtitleDraft, includedIds)
    }
    val previewClips = orderedIncluded.mapNotNull { clipById[it.clipId] }
    val previewableClips = previewClips.filter { it.filePath.isNotBlank() && File(it.filePath).exists() }
    val firstPreviewClipId = orderedIncluded.firstOrNull()?.clipId
    val previewOverlays = remember(firstPreviewClipId, previewEdit.openingTitle, previewEdit.openingSubtitle, capsule.kind) {
        if (firstPreviewClipId == null) {
            emptyList()
        } else {
            listOf(
                MotionOverlayEntity(
                    projectId = 0L,
                    clipId = firstPreviewClipId,
                    motionType = MotionType.TITLE_POP.name,
                    title = previewEdit.openingTitle,
                    subtitle = previewEdit.openingSubtitle,
                    accentHex = TimeCapsuleNaming.accentHex(capsule.kind),
                    startOffsetMs = 150L,
                    durationMs = 2200L
                )
            )
        }
    }

    fun moveClip(index: Int, delta: Int) {
        val target = index + delta
        if (index !in includedIds.indices || target !in includedIds.indices) return
        val mutable = includedIds.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(target, item)
        includedIds = mutable
    }

    fun removeClip(clipId: Long) {
        includedIds = includedIds.filterNot { it == clipId }
    }

    fun addClip(clipId: Long) {
        if (clipId !in includedIds) includedIds = includedIds + clipId
    }

    val canSubmit = orderedIncluded.isNotEmpty() && !isCreatingDraft
    val submit: (TimeCapsuleLaunchAction) -> Unit = { action ->
        if (orderedIncluded.isNotEmpty() && !isCreatingDraft) {
            onCreateCapsule(
                TimeCapsuleEngine.buildEdit(capsule, titleDraft, openingTitleDraft, openingSubtitleDraft, includedIds),
                action
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (capsule.isDemo) {
                CueStatusBanner(
                    title = "演示数据 · 非真实拍摄",
                    message = "该胶囊包含程序生成的演示片段；生成的工程、开场标题卡与导出成片都会保留「演示数据」标注，移出全部演示片段后自动取消标注。",
                    status = CueStatus.DEMO
                )
            }

            // 基础信息 + 标题 / 片头编辑
            StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 14.dp) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CueTag(text = capsule.kind.label, status = capsuleKindStatus(capsule.kind))
                    if (capsule.isDemo) {
                        CueTag(
                            text = if (capsule.demoClipCount == capsule.clips.size) "演示数据" else "含演示数据",
                            status = CueStatus.DEMO
                        )
                    }
                    CueTag(text = "端侧离线", status = CueStatus.NEUTRAL, showDot = false)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "成片标题与片头（可编辑）",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                CueTextField(
                    value = titleDraft,
                    onValueChange = { if (it.length <= TimeCapsuleNaming.PROJECT_TITLE_MAX) titleDraft = it },
                    label = "成片标题（≤${TimeCapsuleNaming.PROJECT_TITLE_MAX}字）",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                CueTextField(
                    value = openingTitleDraft,
                    onValueChange = { if (it.length <= TimeCapsuleNaming.TITLE_CARD_MAX_TITLE) openingTitleDraft = it },
                    label = "开场标题卡主标题（≤${TimeCapsuleNaming.TITLE_CARD_MAX_TITLE}字）",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                CueTextField(
                    value = openingSubtitleDraft,
                    onValueChange = { if (it.length <= TimeCapsuleNaming.TITLE_CARD_MAX_SUBTITLE) openingSubtitleDraft = it },
                    label = "开场副标题 / 回顾旁白（≤${TimeCapsuleNaming.TITLE_CARD_MAX_SUBTITLE}字）",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "端侧建议：${capsule.suggestedStyle.displayName} · BGM ${capsule.suggestedBgm.displayName} · 调色 ${capsule.suggestedLut.displayName} · 目标 ${capsule.suggestedTargetDurationSec} 秒",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.AccentBlue
                )
                Text(
                    text = "实际工程标题：${previewEdit.title}；开场标题卡：${previewEdit.openingTitle} / ${previewEdit.openingSubtitle}",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                Text(
                    text = "进入剪辑台后仍可调整叙事风格、BGM、调色、画幅、字幕与标题卡。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }

            // 预览：复用成片监视器 + 片头标题卡
            StudioCard(cornerRadius = CueDimens.radiusXl, contentPadding = 12.dp) {
                Text(
                    text = "预览（按当前入选顺序连播）",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "复用成片监视器：片头实时叠加当前开场标题卡，BGM / 调色与既有导出管线同口径；调整顺序或移出片段后预览自动重载。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (previewableClips.isNotEmpty()) {
                    VideoClipPreviewPlayer(
                        clip = previewableClips.firstOrNull(),
                        modifier = Modifier.fillMaxWidth(),
                        playlistClips = previewClips.map { it.copy(includeInEdit = true) },
                        motionOverlays = previewOverlays,
                        bgmTrack = capsule.suggestedBgm,
                        colorLut = capsule.suggestedLut,
                        aiDisclosureEnabled = false,
                        showSequenceToggle = true,
                        defaultFullSequence = true,
                        subtitleStyle = SubtitleStylePreset.CLASSIC_DARK,
                        holdOriginalEnabled = false,
                        voiceEnhanceDspEnabled = false
                    )
                } else {
                    Text(
                        text = "所选片段暂无可播放的本机视频文件（片段可能已被移动或删除）；仍可查看下方素材信息并保存草稿。",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.AccentCoralInk
                    )
                }
            }

            // 入选片段编辑
            CueSectionHeader(title = "入选片段 (${orderedIncluded.size}) · 总时长 ${TimeCapsuleNaming.formatDuration(orderedIncluded.sumOf { it.durationMs })}")
            if (orderedIncluded.isEmpty()) {
                CueStatusBanner(
                    message = "至少保留 1 段素材才能生成草稿；可从下方「备选片段」重新加入。",
                    status = CueStatus.WARNING
                )
            }
            orderedIncluded.forEachIndexed { index, meta ->
                CapsuleClipEditorRow(
                    meta = meta,
                    clip = clipById[meta.clipId],
                    ordinal = index + 1,
                    included = true,
                    canMoveUp = index > 0,
                    canMoveDown = index < orderedIncluded.lastIndex,
                    onMoveUp = { moveClip(index, -1) },
                    onMoveDown = { moveClip(index, 1) },
                    onToggle = { removeClip(meta.clipId) }
                )
            }

            if (excluded.isNotEmpty()) {
                CueSectionHeader(title = "备选片段 (${excluded.size}) · 点击加入成片")
                excluded.forEach { meta ->
                    CapsuleClipEditorRow(
                        meta = meta,
                        clip = clipById[meta.clipId],
                        ordinal = 0,
                        included = false,
                        canMoveUp = false,
                        canMoveDown = false,
                        onMoveUp = {},
                        onMoveDown = {},
                        onToggle = { addClip(meta.clipId) }
                    )
                }
            }

            // 聚合依据与引擎说明
            StudioCard(
                cornerRadius = CueDimens.radiusXl,
                containerColor = CueColors.SurfaceSubtle,
                contentPadding = 14.dp
            ) {
                Text(
                    text = "为什么这样聚合",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                capsule.reasons.forEach { reason ->
                    Text(
                        text = "· $reason",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.InkSecondary
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "引擎：${capsule.engineLabel.ifBlank { TimeCapsuleNaming.ENGINE_LABEL }}；聚合与提醒仅在本机完成，不调用云端、不联网。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                Text(
                    text = "保存 / 导出会复制所选片段为新的回忆工程（不改动源素材与源工程），保留原始拍摄时间与逐片段入选依据，并在首段写入可继续编辑的开场标题卡动效。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        }

        // 底部固定操作区
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CueSecondaryButton(
                    text = "直接导出成片",
                    onClick = { submit(TimeCapsuleLaunchAction.EXPORT_NOW) },
                    modifier = Modifier.weight(1f),
                    enabled = canSubmit,
                    icon = Icons.Outlined.Download
                )
                CuePrimaryButton(
                    text = "进入剪辑台编辑",
                    onClick = { submit(TimeCapsuleLaunchAction.OPEN_EDITOR) },
                    modifier = Modifier.weight(1.15f),
                    enabled = canSubmit,
                    loading = isCreatingDraft,
                    icon = Icons.Outlined.MovieCreation
                )
            }
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CueTextAction(
                    text = if (isCreatingDraft) "正在生成回忆工程…" else "仅保存草稿到项目页",
                    onClick = { submit(TimeCapsuleLaunchAction.SAVE_DRAFT) },
                    enabled = canSubmit,
                    status = CueStatus.NEUTRAL
                )
            }
            Text(
                text = "直接导出 = 生成草稿 → 进入剪辑台 → 立即沿用既有 Media3 离线导出管线（含开场标题卡与演示数据标注）；进入剪辑台后可随时重新导出。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
private fun CapsuleClipEditorRow(
    meta: CapsuleClip,
    clip: ClipEntity?,
    ordinal: Int,
    included: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggle: () -> Unit
) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusLg,
        containerColor = if (included) CueColors.CardSurface else CueColors.SurfaceSubtle,
        contentPadding = 10.dp
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            if (included) {
                Text(
                    text = "#$ordinal",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.AccentBlue,
                    modifier = Modifier
                        .width(26.dp)
                        .padding(top = 2.dp)
                )
            }
            VideoThumbnailBox(
                thumbnailPath = clip?.thumbnailPath.orEmpty(),
                modifier = Modifier.size(width = 72.dp, height = 52.dp),
                cornerRadius = CueDimens.radiusSm
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CueTag(
                        text = meta.roleLabel,
                        status = if (meta.isDemo) CueStatus.DEMO else CueStatus.NEUTRAL,
                        showDot = !meta.isDemo
                    )
                    if (meta.isHighQuality) CueTag(text = "高画质", status = CueStatus.SUCCESS)
                }
                Text(
                    text = "拍摄 ${TimeCapsuleNaming.formatDate(meta.capturedAtMs)} · 画质分 ${meta.qualityScore} · ${TimeCapsuleNaming.formatDuration(meta.durationMs)}${if (meta.hasVoiceNote) " · 含口述" else ""}",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = meta.reason,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (meta.voiceExcerpt.isNotBlank()) {
                    Text(
                        text = "口述线索：${meta.voiceExcerpt}",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.AccentBlue,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (included) {
                CueTextAction(
                    text = "上移",
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    status = CueStatus.NEUTRAL
                )
                CueTextAction(
                    text = "下移",
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    status = CueStatus.NEUTRAL
                )
                CueTextAction(
                    text = "移出",
                    onClick = onToggle,
                    status = CueStatus.ERROR
                )
            } else {
                CueTextAction(
                    text = "加入成片",
                    onClick = onToggle,
                    status = CueStatus.INFO
                )
            }
        }
    }
}
