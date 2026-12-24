package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.caption.ContextCaptionCandidate
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * 杂志风双语关键词注脚卡（仅从已核对事实与真实口述/字幕提取，零幻觉）。
 */
@Composable
fun ContextCaptionCard(
    candidates: List<ContextCaptionCandidate>,
    onInsertOverlay: (ContextCaptionCandidate) -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        containerColor = CueColors.CardSurface,
        borderColor = CueColors.BorderHairline,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Outlined.Subtitles,
                    contentDescription = null,
                    tint = CueColors.AccentBlue,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "双语关键词注脚卡",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CueTag(text = "事实抽取·零幻觉", status = CueStatus.NEUTRAL, showDot = false)
        }
        Spacer(Modifier.height(5.dp))
        if (candidates.isEmpty()) {
            Text(
                text = "核对事实卡片或在口述/字幕中提到常见词条（如拿铁、日落、展览）后，可一键生成杂志风角落双语注脚。",
                fontSize = 11.sp,
                color = CueColors.InkSecondary
            )
        } else {
            Text(
                text = "仅提取已核对事实与真实口述高频词，点击即添加至对应片段的角标花字轨：",
                fontSize = 11.sp,
                color = CueColors.InkSecondary
            )
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                candidates.forEach { cand ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CueColors.SurfaceSubtle)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${cand.titleZh} · ${cand.subtitleEn}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CueColors.InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "来源：${cand.sourceLabel}",
                                fontSize = 10.sp,
                                color = CueColors.InkSecondary,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(CueColors.AccentBlue)
                                .clickable { onInsertOverlay(cand) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "加入角标",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}
