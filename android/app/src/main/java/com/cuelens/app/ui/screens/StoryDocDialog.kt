package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.storydoc.AdaptiveBgmMood
import com.cuelens.app.storydoc.StoryDocEngine
import com.cuelens.app.storydoc.StoryDocPlan
import com.cuelens.app.storydoc.StoryDocRole
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus

/**
 * 「以文剪片」故事稿重排（J-Cut/L-Cut）与四幕自适应程序配乐弹窗。
 */
@Composable
fun StoryDocDialog(
    clips: List<ClipEntity>,
    onApplyStoryDoc: (StoryDocPlan) -> Unit,
    onGenerateAdaptiveBgm: (AdaptiveBgmMood, Long) -> Unit,
    onDismiss: () -> Unit
) {
    var plan by remember(clips) { mutableStateOf(StoryDocEngine.buildPlan(clips)) }
    var selectedMood by remember { mutableStateOf(AdaptiveBgmMood.GUIDE) }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    CueDialogTitle("故事稿重排 · J/L-Cut")
                }
                CueTag(text = "纯规则·非AI", status = CueStatus.NEUTRAL, showDot = false)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "保留 ${plan.includedCount}/${plan.blocks.size} 段 · 约 ${"%.1f".format(plan.totalIncludedDurationMs / 1000.0)}s",
                        fontSize = 11.sp,
                        color = CueColors.InkSecondary
                    )
                    Text(
                        text = "自动推荐 J/L-Cut",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.AccentBlue,
                        modifier = Modifier.clickable { plan = StoryDocEngine.autoAssignJlCuts(plan) }
                    )
                }

                if (plan.notice.isNotBlank()) {
                    Text(
                        text = plan.notice,
                        fontSize = 10.sp,
                        color = CueColors.AccentBlue
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(plan.blocks, key = { _, b -> b.clipId }) { idx, block ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (block.includeInEdit) CueColors.SurfaceMuted.copy(alpha = 0.7f)
                                    else CueColors.SurfaceMuted.copy(alpha = 0.25f)
                                )
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    CueTag(
                                        text = if (block.role == StoryDocRole.A_ROLL_VOICE) "口播" else "空镜",
                                        status = if (block.role == StoryDocRole.A_ROLL_VOICE) CueStatus.INFO else CueStatus.SUCCESS,
                                        showDot = false
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "${idx + 1}. ${block.title}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CueColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (block.userLocked) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Outlined.Lock,
                                            contentDescription = "已锁定",
                                            tint = CueColors.AccentAmber,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Outlined.ArrowUpward,
                                        contentDescription = "上移",
                                        tint = if (idx > 0) CueColors.InkPrimary else CueColors.InkSecondary.copy(alpha = 0.3f),
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable(enabled = idx > 0) {
                                                plan = StoryDocEngine.moveBlock(plan, idx, idx - 1)
                                            }
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.ArrowDownward,
                                        contentDescription = "下移",
                                        tint = if (idx < plan.blocks.lastIndex) CueColors.InkPrimary else CueColors.InkSecondary.copy(alpha = 0.3f),
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable(enabled = idx < plan.blocks.lastIndex) {
                                                plan = StoryDocEngine.moveBlock(plan, idx, idx + 1)
                                            }
                                    )
                                }
                            }
                            Text(
                                text = block.textSnippet,
                                fontSize = 11.sp,
                                color = if (block.includeInEdit) CueColors.InkSecondary else CueColors.InkSecondary.copy(alpha = 0.5f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = block.cutMode.label,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CueColors.AccentBlue,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(CueColors.AccentBlueSoft)
                                        .clickable { plan = StoryDocEngine.cycleCutMode(plan, block.clipId) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                                Text(
                                    text = if (block.includeInEdit) "移除" else "恢复",
                                    fontSize = 10.sp,
                                    color = if (block.userLocked && block.includeInEdit) CueColors.InkSecondary else CueColors.AccentCoral,
                                    modifier = Modifier.clickable { plan = StoryDocEngine.toggleInclude(plan, block.clipId) }
                                )
                            }
                        }
                    }
                }

                // 四幕自适应程序配乐合成栏（纯 Kotlin 16kHz PCM WAV，免版权）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CueColors.SurfaceMuted.copy(alpha = 0.6f))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.MusicNote,
                            contentDescription = null,
                            tint = CueColors.AccentBlue,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "四幕自适应程序配乐（本地 WAV · 免版权）",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AdaptiveBgmMood.entries.forEach { mood ->
                            val active = selectedMood == mood
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) CueColors.InkPrimary else CueColors.CardSurface)
                                    .clickable { selectedMood = mood }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "${mood.label} ${mood.bpm}BPM",
                                    fontSize = 10.sp,
                                    color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CueColors.AccentBlueSoft)
                            .clickable {
                                val targetMs = plan.totalIncludedDurationMs.coerceIn(6_000L, 180_000L)
                                onGenerateAdaptiveBgm(selectedMood, targetMs)
                            }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "按当前片长生成并绑定四幕配乐",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.AccentBlue
                        )
                    }
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "应用重排",
                onClick = {
                    onApplyStoryDoc(plan)
                    onDismiss()
                }
            )
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss)
        }
    )
}
