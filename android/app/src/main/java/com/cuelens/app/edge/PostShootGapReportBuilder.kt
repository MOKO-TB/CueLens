package com.cuelens.app.edge

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapReportItem
import com.cuelens.app.model.SlotGapStatus

/**
 * 拍后素材缺口报告：复用现场槽位与片段元数据，在端侧生成可执行补拍清单。
 * 已纠正的自动景别和低权重缺口提示会参与状态/排序，不将演示素材冒充真实拍摄。
 */
object PostShootGapReportBuilder {

    fun build(
        projectId: Long,
        projectTitle: String,
        slots: List<ShotSlotEntity>,
        clips: List<ClipEntity>,
        calibration: FeedbackCalibrationStore = FeedbackCalibrationStore(),
        isDemoData: Boolean = false
    ): PostShootGapReport {
        val usableClips = clips.filter { it.includeInEdit && isUsable(it) }
        val items = slots.sortedBy { it.orderIndex }.map { slot ->
            val linked = clips.filter { it.slotId == slot.id }
            // 兼容旧数据：槽位未绑定时，同景别（含用户纠正标签）可用素材可替代该镜头。
            val sameType = usableClips.filter {
                it.slotId == null && effectiveShotType(it) == ShotType.fromNameSafe(slot.shotType)
            }
            val fallback = if (linked.isEmpty()) sameType else emptyList()
            val effective = if (linked.isNotEmpty()) linked else fallback
            val usable = effective.count { isUsable(it) }
            val status = when {
                usable > 0 -> SlotGapStatus.COVERED
                effective.isNotEmpty() -> SlotGapStatus.LOW_QUALITY
                else -> SlotGapStatus.MISSING
            }
            val type = ShotType.fromNameSafe(slot.shotType)
            SlotGapReportItem(
                slotId = slot.id,
                orderIndex = slot.orderIndex,
                title = slot.title,
                shotType = type,
                guidance = slot.guidance,
                clipCount = effective.size,
                usableClipCount = usable,
                clipIds = effective.map { it.id },
                status = status,
                advice = adviceFor(slot, status, type, linked.isEmpty() && fallback.isNotEmpty())
            )
        }.sortedWith(
            compareBy<SlotGapReportItem> { statusRank(it.status) }
                .thenBy { -calibration.hintWeight(it.shotType) }
                .thenBy { -calibration.correctionPenalty(it.shotType) }
                .thenBy { it.orderIndex }
        )

        val covered = items.count { it.status == SlotGapStatus.COVERED }
        val total = items.size.coerceAtLeast(1)
        val percent = if (items.isEmpty()) 0 else (covered * 100 / total)
        val calibrated = calibration.snapshot().let {
            it.shotCorrections.isNotEmpty() || it.qualityCorrections.isNotEmpty() ||
                it.rejectedHintTypes.isNotEmpty() || it.usefulHintTypes.isNotEmpty()
        }
        val summary = if (items.isEmpty()) {
            "尚未生成镜头槽位，请先创建拍摄意图。"
        } else {
            "共 ${items.size} 个槽位，$covered 个已有可用镜头，${items.size - covered} 个建议补拍或寻找替代素材。"
        }
        return PostShootGapReport(
            projectId = projectId,
            projectTitle = projectTitle,
            isDemoData = isDemoData,
            totalSlots = items.size,
            coveredSlots = covered,
            completionPercent = percent,
            items = items,
            summary = summary,
            calibrationNote = if (calibrated) {
                "已按你的标签纠正与提示反馈调整清单顺序；统计仅保存在本机。"
            } else {
                "标签纠正与“有用/没用”反馈会调整后续清单顺序，统计仅保存在本机。"
            }
        )
    }

    private fun statusRank(status: SlotGapStatus): Int = when (status) {
        SlotGapStatus.MISSING -> 0
        SlotGapStatus.LOW_QUALITY -> 1
        SlotGapStatus.COVERED -> 2
    }

    private fun effectiveShotType(clip: ClipEntity): ShotType =
        ShotType.fromNameSafe(clip.userShotType ?: clip.shotType)

    private fun isUsable(clip: ClipEntity): Boolean = when (
        QualityLabel.entries.firstOrNull { it.name == clip.userQualityLabel }
    ) {
        QualityLabel.GOOD -> true
        QualityLabel.NEEDS_RETAKE -> false
        null -> clip.sharpnessScore >= 38 && clip.stabilityScore >= 42 && clip.exposureScore >= 35
    }

    private fun adviceFor(
        slot: ShotSlotEntity,
        status: SlotGapStatus,
        type: ShotType,
        usedFallback: Boolean
    ): String = when (status) {
        SlotGapStatus.COVERED -> if (usedFallback) {
            "可暂用同景别素材替代「${slot.title}」；若时间允许，仍建议补拍对应主体。"
        } else {
            "已有可用镜头，可进入剪辑台检查构图与叙事位置。"
        }
        SlotGapStatus.LOW_QUALITY ->
            "现有镜头清晰度/稳定性/曝光不足，建议重拍：${slot.guidance}；紧急时可截取较稳片段并标注画质限制。"
        SlotGapStatus.MISSING -> when (type) {
            ShotType.WIDE -> "补拍 3~5 秒固定或缓慢横移全景：${slot.guidance}。替代：用一张同场景全景照片做动态镜头。"
            ShotType.MEDIUM -> "补拍主体中景并保持 3 秒稳定：${slot.guidance}。替代：从现有较长镜头裁切主体段落。"
            ShotType.CLOSE_UP -> "靠近主体拍纹理/文字特写并点按对焦：${slot.guidance}。替代：使用画面清晰的风物细节空镜。"
            ShotType.INTERACTION -> "补拍自然交流或动作瞬间：${slot.guidance}。替代：保留真实口述，说明现场互动。"
            ShotType.TRANSITION -> "补拍推门、脚步或遮挡移开：${slot.guidance}。替代：剪辑台用硬切/叠化连接前后镜头。"
            ShotType.TALKING -> "补录 5 秒真实感受，可离线语音场记：${slot.guidance}。替代：保留已有口述字幕并避免虚构内容。"
        }
    }
}
