package com.cuelens.app.storydoc

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.travelogue.TravelogueEngineInfo

/**
 * 「以文剪片」故事稿重排 & J-Cut / L-Cut 自动声画错位衔接引擎（纯 Kotlin）。
 */
object StoryDocEngine {
    const val REASON_PREFIX = "[故事稿·J/L-Cut]"
    const val J_CUT_LEAD_MS = 450L
    const val L_CUT_TAIL_MS = 550L

    fun buildPlan(clips: List<ClipEntity>): StoryDocPlan {
        val eligible = clips
            .filter { it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }, { it.id }))

        val blocks = eligible.mapIndexed { idx, clip ->
            val spoken = clip.voiceNote.ifBlank { clip.subtitleDraft }.trim()
            val role = if (spoken.isNotBlank()) StoryDocRole.A_ROLL_VOICE else StoryDocRole.B_ROLL_VISUAL
            val title = clip.userShotType?.takeIf { it.isNotBlank() } ?: clip.shotType
            val defaultCut = when {
                idx > 0 && role == StoryDocRole.A_ROLL_VOICE && eligible[idx - 1].voiceNote.isBlank() ->
                    StoryDocCutMode.J_CUT
                idx < eligible.lastIndex && role == StoryDocRole.A_ROLL_VOICE && eligible[idx + 1].voiceNote.isBlank() ->
                    StoryDocCutMode.L_CUT
                else -> StoryDocCutMode.HARD_CUT
            }
            val start = clip.trimStartMs.coerceAtLeast(0L)
            val end = if (clip.trimEndMs > start) clip.trimEndMs else clip.durationMs
            StoryDocBlock(
                clipId = clip.id,
                orderIndex = idx,
                role = role,
                title = title,
                textSnippet = spoken.ifBlank { "（无口播 · 画面空镜）" },
                durationMs = (end - start).coerceAtLeast(500L),
                includeInEdit = clip.includeInEdit,
                userLocked = clip.userLocked,
                cutMode = defaultCut
            )
        }
        return StoryDocPlan(blocks = blocks)
    }

    fun moveBlock(plan: StoryDocPlan, fromIndex: Int, toIndex: Int): StoryDocPlan {
        if (fromIndex !in plan.blocks.indices || toIndex !in plan.blocks.indices || fromIndex == toIndex) {
            return plan
        }
        val mutable = plan.blocks.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return plan.copy(
            blocks = mutable.mapIndexed { i, b -> b.copy(orderIndex = i) },
            notice = "已调整故事稿顺序"
        )
    }

    fun toggleInclude(plan: StoryDocPlan, clipId: Long): StoryDocPlan {
        val target = plan.blocks.firstOrNull { it.clipId == clipId } ?: return plan
        if (target.userLocked && target.includeInEdit) {
            return plan.copy(notice = "该镜头已锁定保护，无法在故事稿中删去")
        }
        val updated = plan.blocks.map { block ->
            if (block.clipId == clipId) block.copy(includeInEdit = !block.includeInEdit) else block
        }
        return plan.copy(
            blocks = updated,
            notice = if (target.includeInEdit) "已将段落移出成片" else "已恢复段落进入成片"
        )
    }

    fun cycleCutMode(plan: StoryDocPlan, clipId: Long): StoryDocPlan {
        val modes = StoryDocCutMode.entries
        val updated = plan.blocks.map { block ->
            if (block.clipId == clipId) {
                val next = modes[(modes.indexOf(block.cutMode) + 1) % modes.size]
                block.copy(cutMode = next)
            } else {
                block
            }
        }
        return plan.copy(blocks = updated, notice = "已切换衔接切法")
    }

    /**
     * 一键为 A-Roll / B-Roll 交替边界自动配置 J-Cut / L-Cut。
     */
    fun autoAssignJlCuts(plan: StoryDocPlan): StoryDocPlan {
        val updated = plan.blocks.mapIndexed { idx, block ->
            val prevRole = plan.blocks.getOrNull(idx - 1)?.role
            val nextRole = plan.blocks.getOrNull(idx + 1)?.role
            val mode = when {
                block.role == StoryDocRole.A_ROLL_VOICE && prevRole == StoryDocRole.B_ROLL_VISUAL ->
                    StoryDocCutMode.J_CUT
                block.role == StoryDocRole.A_ROLL_VOICE && nextRole == StoryDocRole.B_ROLL_VISUAL ->
                    StoryDocCutMode.L_CUT
                else -> StoryDocCutMode.HARD_CUT
            }
            block.copy(cutMode = mode)
        }
        return plan.copy(blocks = updated, notice = "已按口播/空镜自动推荐 J/L-Cut")
    }

    /**
     * 将故事稿计划落盘为更新后的 ClipEntity 列表，保留未参与的过场片段在末尾。
     */
    fun applyJlCutFlow(plan: StoryDocPlan, clips: List<ClipEntity>): StoryDocApplyResult {
        val byId = clips.associateBy { it.id }
        val touchedIds = mutableSetOf<Long>()
        val updated = mutableListOf<ClipEntity>()
        var jlCount = 0

        plan.blocks.forEachIndexed { idx, block ->
            val orig = byId[block.clipId] ?: return@forEachIndexed
            touchedIds += orig.id
            val isJl = block.cutMode != StoryDocCutMode.HARD_CUT
            if (isJl && block.includeInEdit) jlCount++
            val fadeIn = when (block.cutMode) {
                StoryDocCutMode.J_CUT -> maxOf(orig.audioFadeInMs, J_CUT_LEAD_MS)
                else -> orig.audioFadeInMs
            }
            val fadeOut = when (block.cutMode) {
                StoryDocCutMode.L_CUT -> maxOf(orig.audioFadeOutMs, L_CUT_TAIL_MS)
                else -> orig.audioFadeOutMs
            }
            val transition = if (isJl) ClipTransition.CROSS_DISSOLVE.name else orig.transitionType
            val reason = when (block.cutMode) {
                StoryDocCutMode.J_CUT -> "$REASON_PREFIX J-Cut 声先入 ${J_CUT_LEAD_MS}ms"
                StoryDocCutMode.L_CUT -> "$REASON_PREFIX L-Cut 声延后 ${L_CUT_TAIL_MS}ms"
                StoryDocCutMode.HARD_CUT -> "$REASON_PREFIX 故事稿重排直切"
            }
            val safeInclude = if (orig.userLocked) true else block.includeInEdit
            updated += orig.copy(
                timelineOrder = idx,
                includeInEdit = safeInclude,
                transitionType = transition,
                audioFadeInMs = fadeIn,
                audioFadeOutMs = fadeOut,
                selectionReason = reason
            )
        }

        // 保留未纳入故事稿的片段（如 ROUTE_INTERSTITIAL 手账过场）
        clips.filter { it.id !in touchedIds }.forEachIndexed { extraIdx, extra ->
            updated += extra.copy(timelineOrder = updated.size + extraIdx)
        }

        val includedCount = updated.count { it.includeInEdit }
        return StoryDocApplyResult(
            updatedClips = updated,
            jlCutCount = jlCount,
            includedCount = includedCount,
            summary = "已重排 $includedCount 条镜头，应用 $jlCount 处 J/L-Cut 衔接"
        )
    }
}
