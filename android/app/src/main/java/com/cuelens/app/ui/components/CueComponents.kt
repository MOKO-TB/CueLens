package com.cuelens.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.ShotType
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

// ---------------------------------------------------------------------------
// 按钮：主操作 = 墨黑实心；次操作 = 卡片底 + 细描边；三级/卡片内操作 = 浅色调胶囊；
// 行内文字操作 = 12sp 半粗文字按钮。所有可点击元素触控热区 ≥ 48dp。
// ---------------------------------------------------------------------------

@Composable
fun CuePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    loading: Boolean = false
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.heightIn(min = CueDimens.buttonHeight),
        shape = RoundedCornerShape(CueDimens.radiusMd),
        colors = ButtonDefaults.buttonColors(
            containerColor = CueColors.InkPrimary,
            contentColor = CueColors.OnInkPrimary,
            disabledContainerColor = CueColors.InkMuted.copy(alpha = 0.35f),
            disabledContentColor = CueColors.OnInkPrimary
        ),
        contentPadding = CueDimens.buttonContentPadding
    ) {
        when {
            loading -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(CueDimens.iconSizeSm),
                    strokeWidth = 2.dp,
                    color = CueColors.OnInkPrimary
                )
                Spacer(modifier = Modifier.width(CueDimens.spaceSm))
            }
            icon != null -> {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = CueColors.OnInkPrimary,
                    modifier = Modifier.size(CueDimens.iconSizeSm)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
        }
        Text(
            text = text,
            fontSize = CueTypography.bodySize,
            fontWeight = CueTypography.emphasisWeight,
            lineHeight = CueTypography.bodyLine
        )
    }
}

@Composable
fun CueSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    compact: Boolean = false,
    destructive: Boolean = false
) {
    val contentColor = if (destructive) CueColors.AccentCoral else CueColors.InkPrimary
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(
            min = if (compact) CueDimens.buttonHeightCompact else CueDimens.buttonHeight
        ),
        shape = RoundedCornerShape(CueDimens.radiusMd),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = CueColors.CardSurface,
            contentColor = contentColor
        ),
        border = BorderStroke(
            CueDimens.strokeHairline,
            if (destructive) CueColors.AccentCoralBorder else CueColors.BorderHairline
        ),
        contentPadding = CueDimens.buttonContentPadding
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(CueDimens.iconSizeSm)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = text,
            fontSize = CueTypography.bodySize,
            fontWeight = CueTypography.emphasisWeight,
            lineHeight = CueTypography.bodyLine
        )
    }
}

/** 浅色调（tinted）胶囊按钮：用于卡片内的三级操作，例如「查看清单」「去补拍」。 */
@Composable
fun CueTonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    status: CueStatus = CueStatus.INFO,
    icon: ImageVector? = null,
    compact: Boolean = true,
    enabled: Boolean = true
) {
    StudioPill(
        onClick = onClick,
        modifier = modifier,
        containerColor = status.container,
        borderColor = status.border,
        horizontalPadding = 14.dp,
        verticalPadding = 0.dp,
        cornerRadius = CueDimens.radiusMd,
        minHeight = if (compact) CueDimens.buttonHeightCompact else CueDimens.buttonHeight,
        minTouchTarget = true,
        enabled = enabled
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = status.content,
                    modifier = Modifier.size(CueDimens.iconSizeSm)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                fontSize = CueTypography.captionSize,
                fontWeight = CueTypography.emphasisWeight,
                color = status.content,
                maxLines = 1
            )
        }
    }
}

/** 行内文字操作（Material TextButton 自带 48dp 触控占位）。 */
@Composable
fun CueTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    status: CueStatus = CueStatus.INFO,
    enabled: Boolean = true
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            fontSize = CueTypography.captionSize,
            fontWeight = CueTypography.emphasisWeight,
            lineHeight = CueTypography.captionLine,
            color = status.content,
            modifier = Modifier.alpha(if (enabled) 1f else 0.38f)
        )
    }
}

// ---------------------------------------------------------------------------
// 标签 / 横幅 / 分组标题 / 空态
// ---------------------------------------------------------------------------

/**
 * 状态标签：左侧色点传达状态色，文字使用可读前景色（浅色模式下绿/橙/红文字回退为墨色）。
 */
@Composable
fun CueTag(
    text: String,
    modifier: Modifier = Modifier,
    status: CueStatus = CueStatus.NEUTRAL,
    showDot: Boolean = true
) {
    val shape = RoundedCornerShape(CueDimens.radiusSm)
    Row(
        modifier = modifier
            .clip(shape)
            .background(status.container)
            .border(CueDimens.strokeHairline, status.border, shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(status.accent)
            )
            Spacer(modifier = Modifier.width(5.dp))
        }
        Text(
            text = text,
            fontSize = CueTypography.tagSize,
            lineHeight = CueTypography.tagLine,
            fontWeight = CueTypography.emphasisWeight,
            color = status.content,
            maxLines = 1
        )
    }
}

/** 反馈 / 提示横条：成功确认、错误、演示声明、进行中提示等统一使用。 */
@Composable
fun CueStatusBanner(
    message: String,
    status: CueStatus,
    modifier: Modifier = Modifier,
    title: String? = null,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(CueDimens.radiusLg)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(status.container)
            .border(CueDimens.strokeHairline, status.border, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon ?: status.defaultIcon(),
            contentDescription = null,
            tint = status.accent,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            if (title != null) {
                Text(
                    text = title,
                    fontSize = CueTypography.bodySize,
                    lineHeight = CueTypography.bodyLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary
                )
            }
            Text(
                text = message,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkPrimary
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.width(4.dp))
            CueTextAction(text = actionLabel, onClick = onAction, status = CueStatus.NEUTRAL)
        }
    }
}

@Composable
private fun CueStatus.defaultIcon(): ImageVector = when (this) {
    CueStatus.NEUTRAL -> Icons.Outlined.Info
    CueStatus.INFO -> Icons.Outlined.Info
    CueStatus.SUCCESS -> Icons.Outlined.CheckCircle
    CueStatus.WARNING -> Icons.Outlined.WarningAmber
    CueStatus.ERROR -> Icons.Outlined.ErrorOutline
    CueStatus.DEMO -> Icons.Outlined.Science
}

/** 分组标题：15sp 半粗，可带右侧操作。 */
@Composable
fun CueSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = CueTypography.sectionTitleSize,
            lineHeight = CueTypography.sectionTitleLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

/** 弹窗标题：可选图标 + 17sp 粗体标题 + 12sp 副标题。 */
@Composable
fun CueDialogTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = CueColors.AccentBlue
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(CueDimens.iconSizeMd)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = title,
                fontSize = CueTypography.dialogTitleSize,
                lineHeight = CueTypography.dialogTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
        }
        if (subtitle != null) {
            Text(
                text = subtitle,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
    }
}

/** 空态：圆形浅底图标 + 标题 + 说明 + 可选操作。 */
@Composable
fun CueEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    icon: ImageVector = Icons.Outlined.Inbox,
    status: CueStatus = CueStatus.NEUTRAL,
    action: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(status.container)
                .border(CueDimens.strokeHairline, status.border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = status.accent,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            fontSize = CueTypography.cardTitleSize,
            lineHeight = CueTypography.cardTitleLine,
            fontWeight = FontWeight.Medium,
            color = CueColors.InkPrimary,
            textAlign = TextAlign.Center
        )
        if (body != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = body,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary,
                textAlign = TextAlign.Center
            )
        }
        if (action != null) {
            Spacer(modifier = Modifier.height(12.dp))
            action()
        }
    }
}

// ---------------------------------------------------------------------------
// 选择控件 / 开关行 / 输入框 / 弹窗容器
// ---------------------------------------------------------------------------

/**
 * 单选胶囊组：选中 = 墨黑实心；未选中 = 浅灰底 + 细描边。视觉高度 40dp，触控 48dp。
 * [columns] 为 null 时按 FlowRow 自动换行；指定列数时等宽网格（用于窄屏弹窗）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> CueChoiceChips(
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    columns: Int? = null
) {
    if (columns != null && columns > 1) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.chunked(columns).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowItems.forEach { option ->
                        Box(modifier = Modifier.weight(1f)) {
                            CueChoiceChip(
                                text = label(option),
                                selected = option == selected,
                                onClick = { onSelect(option) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    repeat(columns - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    } else {
        FlowRow(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            options.forEach { option ->
                CueChoiceChip(
                    text = label(option),
                    selected = option == selected,
                    onClick = { onSelect(option) }
                )
            }
        }
    }
}

@Composable
private fun CueChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioPill(
        onClick = onClick,
        modifier = modifier,
        containerColor = if (selected) CueColors.InkPrimary else CueColors.SurfaceMuted,
        borderColor = if (selected) null else CueColors.BorderHairline,
        horizontalPadding = 10.dp,
        verticalPadding = 0.dp,
        cornerRadius = CueDimens.radiusMd,
        minHeight = CueDimens.buttonHeightCompact,
        minTouchTarget = true
    ) {
        Text(
            text = text,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = if (selected) CueTypography.emphasisWeight else FontWeight.Normal,
            color = if (selected) CueColors.OnInkPrimary else CueColors.InkPrimary,
            maxLines = 1,
            textAlign = TextAlign.Center
        )
    }
}

/** 开关行：整行可点击（≥48dp），标题 13sp + 说明 11sp，右侧墨黑开关。 */
@Composable
fun CueSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = CueDimens.touchTarget)
            .clip(RoundedCornerShape(CueDimens.radiusMd))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = CueTypography.bodySize,
                lineHeight = CueTypography.bodyLine,
                color = CueColors.InkPrimary
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        }
        Spacer(modifier = Modifier.width(CueDimens.spaceMd))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = CueColors.InkPrimary,
                checkedThumbColor = CueColors.OnInkPrimary,
                uncheckedTrackColor = CueColors.SurfaceMuted,
                uncheckedThumbColor = CueColors.CardSurface,
                uncheckedBorderColor = CueColors.InkMuted
            )
        )
    }
}

/** 统一描边输入框：12dp 圆角、聚焦描边墨黑、未聚焦描边可见灰、光标品牌蓝。 */
@Composable
fun CueTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    enabled: Boolean = true,
    /** 紧凑标签：用于三列并排的窄输入框，标签使用 11sp 单行不换行，避免「素材\n数」式折行。 */
    compactLabel: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        label = label?.let { text ->
            {
                if (compactLabel) {
                    Text(text, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, softWrap = false)
                } else {
                    Text(text)
                }
            }
        },
        placeholder = placeholder?.let { { Text(it, fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine) } },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        visualTransformation = visualTransformation,
        shape = RoundedCornerShape(CueDimens.radiusMd),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = CueColors.InkPrimary,
            unfocusedBorderColor = CueColors.InkMuted.copy(alpha = 0.6f),
            focusedLabelColor = CueColors.InkPrimary,
            unfocusedLabelColor = CueColors.InkSecondary,
            cursorColor = CueColors.AccentBlue,
            focusedLeadingIconColor = CueColors.InkSecondary,
            unfocusedLeadingIconColor = CueColors.InkMuted,
            focusedPlaceholderColor = CueColors.InkMuted,
            unfocusedPlaceholderColor = CueColors.InkMuted
        )
    )
}

/** 统一弹窗容器：卡片底色、24dp 圆角、无色阶阴影，标题/正文使用调色板前景色。 */
@Composable
fun CueAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        modifier = modifier,
        shape = RoundedCornerShape(CueDimens.radiusXxl),
        containerColor = CueColors.CardSurface,
        iconContentColor = CueColors.InkSecondary,
        titleContentColor = CueColors.InkPrimary,
        textContentColor = CueColors.InkPrimary,
        tonalElevation = 0.dp
    )
}

// ---------------------------------------------------------------------------
// 拍后缺口报告摘要卡（项目页与剪辑台共用，保证两处样式一致）
// ---------------------------------------------------------------------------

/**
 * @param title 卡片标题（项目页「拍后素材缺口报告」/ 剪辑台「拍后素材缺口报告 + 补拍清单」）
 * @param openLabel 打开完整清单的按钮文字
 * @param shootLabel 存在缺口时的补拍按钮文字；null 表示全部槽位已覆盖，不显示补拍操作
 * @param demoNotice 演示数据声明文字，null 表示真实拍摄
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GapReportSummaryCard(
    report: PostShootGapReport,
    title: String,
    openLabel: String,
    usefulLabel: String,
    uselessLabel: String,
    onOpenReport: () -> Unit,
    onShootFirstGap: () -> Unit,
    onCalibrateHint: (ShotType, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    shootLabel: String? = null,
    demoNotice: String? = null
) {
    val firstGap = report.missingItems.firstOrNull()
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusLg,
        containerColor = CueColors.SurfaceMuted,
        borderColor = CueColors.BorderHairline,
        contentPadding = CueDimens.spaceMd
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = report.summary,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
                Text(
                    text = report.calibrationNote,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary,
                    maxLines = 2
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            CueTonalButton(
                text = openLabel,
                onClick = onOpenReport,
                status = CueStatus.INFO
            )
        }
        if (demoNotice != null) {
            Spacer(modifier = Modifier.height(8.dp))
            CueTag(text = demoNotice, status = CueStatus.DEMO)
        }
        if (firstGap != null && shootLabel != null) {
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                CueTonalButton(
                    text = shootLabel,
                    onClick = onShootFirstGap,
                    status = CueStatus.INFO,
                    icon = Icons.Outlined.Videocam
                )
                CueTextAction(
                    text = usefulLabel,
                    onClick = { onCalibrateHint(firstGap.shotType, true) },
                    status = CueStatus.SUCCESS
                )
                CueTextAction(
                    text = uselessLabel,
                    onClick = { onCalibrateHint(firstGap.shotType, false) },
                    status = CueStatus.ERROR
                )
            }
        }
    }
}
