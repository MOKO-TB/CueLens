package com.cuelens.app.stance

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.model.QualityLabel

/**
 * 口述立场 / 版本规划的输入映射：把 Room 实体（片段、事实核对、逐句字幕）映射为纯 Kotlin 输入。
 *
 * 口径：
 * - 片段按 (timelineOrder, id) 排序后编 orderIndex；界面与依据摘要中的「第 N 段」即该序号（不暴露文件路径）；
 * - 字幕优先取逐句时间轴字幕的中文文本（textZh，按 startMs 排序以「，」连接），没有时回退到字幕草稿；
 * - 可用镜头口径与拍后缺口报告 / 导演笔记一致：用户标 GOOD 可用 / NEEDS_RETRY 不可用，未标时三项画质分达标。
 */
object StanceInputMapper {

    fun isClipQualityUsable(clip: ClipEntity): Boolean = when (
        QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }
    ) {
        QualityLabel.GOOD -> true
        QualityLabel.NEEDS_RETAKE -> false
        null -> clip.sharpnessScore >= 38 && clip.stabilityScore >= 42 && clip.exposureScore >= 35
    }

    fun toStanceInput(
        clips: List<ClipEntity>,
        facts: List<FactCheckEntity>,
        cues: List<SubtitleCueEntity>
    ): StanceInput {
        val ordered = clips.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val cuesByClip = cues.groupBy { it.clipId }
        val clipInputs = ordered.mapIndexed { idx, clip ->
            val cueText = cuesByClip[clip.id].orEmpty()
                .sortedBy { it.startMs }
                .map { it.textZh.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("，")
            StanceClipInput(
                clipId = clip.id,
                orderIndex = idx,
                durationMs = clip.durationMs,
                trimStartMs = clip.trimStartMs,
                trimEndMs = clip.trimEndMs,
                shotType = clip.userShotType ?: clip.shotType,
                includeInEdit = clip.includeInEdit,
                userLocked = clip.userLocked,
                qualityUsable = isClipQualityUsable(clip),
                sharpnessScore = clip.sharpnessScore,
                exposureScore = clip.exposureScore,
                stabilityScore = clip.stabilityScore,
                voiceNote = clip.voiceNote,
                subtitleText = cueText.ifBlank { clip.subtitleDraft },
                subtitleEn = clip.subtitleEn,
                speed = clip.speed,
                transitionType = clip.transitionType,
                volumeGain = clip.volumeGain,
                selectionReason = clip.selectionReason
            )
        }
        val factInputs = facts.map { f ->
            StanceFactInput(
                factId = f.id,
                clipId = f.sourceClipId,
                category = f.category,
                label = f.label,
                valueText = f.valueText,
                verified = f.verified,
                conflictState = f.conflictState,
                sourceType = f.sourceType
            )
        }
        return StanceInput(clips = clipInputs, facts = factInputs)
    }

    fun toPlannerInput(
        projectTitle: String,
        clips: List<ClipEntity>,
        facts: List<FactCheckEntity>,
        cues: List<SubtitleCueEntity>,
        seed: Int = 0
    ): StancePlannerInput {
        val stance = toStanceInput(clips, facts, cues)
        return StancePlannerInput(
            projectTitle = projectTitle,
            clips = stance.clips,
            facts = stance.facts,
            seed = seed
        )
    }
}
