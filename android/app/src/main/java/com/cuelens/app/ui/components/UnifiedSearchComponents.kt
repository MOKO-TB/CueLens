package com.cuelens.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.search.SearchModality
import com.cuelens.app.search.UnifiedSearchHit
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import java.util.Locale

/**
 * 多模态统一素材检索（自然语言定位片段）的相册页组件：
 * 模式切换、示例查询、能力边界横幅与带时间码的可解释命中卡片。
 * 全部沿用 CueDesign / CueComponents 设计语言，不引入新依赖。
 */

/** 相册页检索模式切换：画面相册检索（旧）/ 自然语言定位（新）。 */
@Composable
fun AlbumSearchModeToggle(
    unifiedMode: Boolean,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false to "画面相册检索", true to "自然语言定位").forEach { (mode, label) ->
            val active = unifiedMode == mode
            StudioPill(
                onClick = { onSelect(mode) },
                containerColor = if (active) CueColors.InkPrimary else CueColors.CardSurface,
                borderColor = if (active) null else CueColors.BorderHairline,
                horizontalPadding = 14.dp,
                verticalPadding = 0.dp,
                cornerRadius = CueDimens.radiusMd,
                minHeight = CueDimens.pillHeight,
                minTouchTarget = true
            ) {
                Text(
                    text = label,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = if (active) CueTypography.emphasisWeight else FontWeight.Normal,
                    color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary
                )
            }
        }
    }
}

/** 示例自然语言查询（点击即填入搜索框）。 */
val UNIFIED_SEARCH_EXAMPLES = listOf(
    "找大家笑的时候",
    "找说到价格那句",
    "找那道菜特写",
    "找店名/地点",
    "找高潮章节"
)

@Composable
fun UnifiedSearchExampleChips(
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(UNIFIED_SEARCH_EXAMPLES) { example ->
            StudioPill(
                onClick = { onPick(example) },
                containerColor = CueColors.AccentBlueSoft,
                borderColor = CueColors.AccentBlue.copy(alpha = 0.3f),
                horizontalPadding = 12.dp,
                verticalPadding = 0.dp,
                cornerRadius = CueDimens.radiusMd,
                minHeight = CueDimens.pillHeight,
                minTouchTarget = true
            ) {
                Text(
                    text = example,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.AccentBlue,
                    fontWeight = CueTypography.emphasisWeight
                )
            }
        }
    }
}

private fun modalityStatus(modality: SearchModality): CueStatus = when (modality) {
    SearchModality.VISUAL -> CueStatus.INFO
    SearchModality.SPEECH -> CueStatus.SUCCESS
    SearchModality.VOICE_NOTE -> CueStatus.NEUTRAL
    SearchModality.SOUND_EVENT -> CueStatus.WARNING
    SearchModality.FACT -> CueStatus.NEUTRAL
    SearchModality.CHAPTER -> CueStatus.INFO
}

/**
 * 单条命中卡片：命中模态 + 时间码 + 规则得分 + 可解释依据；
 * 「定位播放」打开预览并跳到命中时刻，「加入时间线」按命中窗口裁剪后加入当前项目，
 * 「引用」复制素材引用文本。项目级事实（无来源片段）仅可引用。
 */
@Composable
fun UnifiedSearchHitCard(
    hit: UnifiedSearchHit,
    clip: ClipEntity?,
    onLocate: () -> Unit,
    onAddToTimeline: () -> Unit,
    onReference: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusXl,
        contentPadding = CueDimens.spaceMd
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                CueTag(hit.modality.displayName, status = modalityStatus(hit.modality))
                CueTag(hit.timecodeLabel, status = CueStatus.NEUTRAL, showDot = false)
                if (hit.clipId != null) {
                    Text(
                        text = "片段#${hit.clipId}",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkMuted
                    )
                }
            }
            Text(
                text = String.format(Locale.US, "规则分 %.2f", hit.score),
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkMuted
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = hit.title,
            fontSize = CueTypography.cardTitleSize,
            lineHeight = CueTypography.cardTitleLine,
            fontWeight = CueTypography.titleWeight,
            color = CueColors.InkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (hit.matchedText.isNotBlank() && hit.matchedText != hit.title) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = hit.matchedText.take(80),
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        hit.evidence.take(3).forEach { line ->
            Text(
                text = "· $line",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (hit.evidence.size > 3) {
            Text(
                text = "· 其余 ${hit.evidence.size - 3} 条依据见定位播放后的片段详情",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkMuted
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CueSecondaryButton(
                text = "定位播放",
                onClick = onLocate,
                enabled = hit.isLocatable && clip != null,
                compact = true,
                modifier = Modifier.weight(1f)
            )
            CueSecondaryButton(
                text = "加入时间线",
                onClick = onAddToTimeline,
                enabled = hit.isLocatable && clip != null,
                compact = true,
                modifier = Modifier.weight(1f)
            )
            CueSecondaryButton(
                text = "引用",
                onClick = onReference,
                compact = true,
                modifier = Modifier.weight(0.7f)
            )
        }
        if (!hit.isLocatable || clip == null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "项目级命中（无来源片段），仅可复制素材引用",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkMuted
            )
        }
    }
}
