package com.cuelens.app.qa

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import kotlin.math.roundToInt

/**
 * 导出前 6 项智能质检门禁（纯 Kotlin 规则体检，零联网，零新依赖，非 AI 模型）。
 *
 * 检查项：
 * 1) 废帧 / 极短片段（或时间线为空）
 * 2) 音量过小或削顶爆音风险
 * 3) 未裁决的事实冲突 / 未核对事实
 * 4) 敏感信息脱敏扫描覆盖度
 * 5) 竖屏导出画幅裁切风险
 * 6) AI 辅助透明披露状态
 */
object PrePublishQaEngine {
    private const val MIN_HEALTHY_CLIP_MS = 800L
    private const val LOW_VOLUME_THRESHOLD = 0.25f
    private const val HIGH_VOLUME_THRESHOLD = 1.55f

    fun evaluate(
        project: ProjectEntity?,
        clips: List<ClipEntity>,
        facts: List<FactCheckEntity>,
        sensitiveRedactionEnabled: Boolean,
        aiDisclosureEnabled: Boolean,
        reframeModeName: String = "CENTER"
    ): PrePublishQaReport {
        val active = clips.filter { it.includeInEdit }
        val items = mutableListOf<PrePublishQaItem>()

        // 1) 时间线与极短废帧检查
        if (active.isEmpty()) {
            items.add(
                PrePublishQaItem(
                    id = "short_or_empty",
                    title = "时间线与废帧检查",
                    status = QaStatus.BLOCK,
                    detail = "当前没有入剪片段，无法导出成片。"
                )
            )
        } else {
            val shortClip = active.firstOrNull { effectiveDurationMs(it) < MIN_HEALTHY_CLIP_MS }
            if (shortClip != null) {
                items.add(
                    PrePublishQaItem(
                        id = "short_or_empty",
                        title = "时间线与废帧检查",
                        status = QaStatus.WARN,
                        detail = "存在极短片段（${effectiveDurationMs(shortClip)}ms），可能出现闪帧或黑帧。",
                        actionLabel = "定位片段",
                        targetClipId = shortClip.id
                    )
                )
            } else {
                items.add(
                    PrePublishQaItem(
                        id = "short_or_empty",
                        title = "时间线与废帧检查",
                        status = QaStatus.PASS,
                        detail = "共 ${active.size} 段入剪片段，时长均健康（≥0.8s）。"
                    )
                )
            }
        }

        // 2) 音量风险检查
        if (active.isEmpty()) {
            items.add(
                PrePublishQaItem(
                    id = "audio_level",
                    title = "音量与爆音检查",
                    status = QaStatus.WARN,
                    detail = "尚无入剪片段可供评估音量。"
                )
            )
        } else {
            val loudClip = active.firstOrNull { it.volumeGain > HIGH_VOLUME_THRESHOLD }
            val avgGain = active.map { it.volumeGain.coerceAtLeast(0f) }.average().toFloat()
            when {
                loudClip != null -> items.add(
                    PrePublishQaItem(
                        id = "audio_level",
                        title = "音量与爆音检查",
                        status = QaStatus.WARN,
                        detail = "片段音量增益高达 ${"%.2f".format(loudClip.volumeGain)}x，存在削顶爆音风险。",
                        actionLabel = "定位片段",
                        targetClipId = loudClip.id
                    )
                )
                avgGain < LOW_VOLUME_THRESHOLD -> items.add(
                    PrePublishQaItem(
                        id = "audio_level",
                        title = "音量与爆音检查",
                        status = QaStatus.WARN,
                        detail = "平均音量偏低（${"%.2f".format(avgGain)}x），建议适当拉升原声或加旁白。"
                    )
                )
                else -> items.add(
                    PrePublishQaItem(
                        id = "audio_level",
                        title = "音量与爆音检查",
                        status = QaStatus.PASS,
                        detail = "平均音量增益 ${"%.2f".format(avgGain)}x，处于安全区间。"
                    )
                )
            }
        }

        // 3) 事实冲突与核对
        val conflictFact = facts.firstOrNull { it.conflictState.equals("CONFLICT", ignoreCase = true) }
        val unverifiedCount = facts.count { !it.verified && it.valueText.isNotBlank() }
        when {
            conflictFact != null -> items.add(
                PrePublishQaItem(
                    id = "fact_conflict",
                    title = "事实核对与冲突",
                    status = QaStatus.BLOCK,
                    detail = "存在未裁决的口述/画面冲突（${conflictFact.label.ifBlank { conflictFact.valueText }}），请先核对。",
                    actionLabel = "定位来源",
                    targetClipId = conflictFact.sourceClipId
                )
            )
            unverifiedCount > 0 -> items.add(
                PrePublishQaItem(
                    id = "fact_conflict",
                    title = "事实核对与冲突",
                    status = QaStatus.WARN,
                    detail = "尚有 $unverifiedCount 条关键事实待人工勾选核对。"
                )
            )
            else -> items.add(
                PrePublishQaItem(
                    id = "fact_conflict",
                    title = "事实核对与冲突",
                    status = QaStatus.PASS,
                    detail = if (facts.isEmpty()) "无待核对冲突记录。" else "全部 ${facts.size} 条事实已核对完毕。"
                )
            )
        }

        // 4) 敏感信息脱敏扫描
        val scannable = active.filter { it.mediaSourceType != "ROUTE_INTERSTITIAL" }
        val unscanned = scannable.firstOrNull { it.sensitiveScanJson.isBlank() }
        when {
            !sensitiveRedactionEnabled -> items.add(
                PrePublishQaItem(
                    id = "sensitive_scan",
                    title = "敏感信息脱敏",
                    status = QaStatus.WARN,
                    detail = "敏感信息脱敏开关当前已关闭，公开发布前建议确认无车牌/隐私信息。"
                )
            )
            unscanned != null -> items.add(
                PrePublishQaItem(
                    id = "sensitive_scan",
                    title = "敏感信息脱敏",
                    status = QaStatus.WARN,
                    detail = "仍有 ${scannable.count { it.sensitiveScanJson.isBlank() }} 段素材未执行启发式敏感扫描。",
                    actionLabel = "定位片段",
                    targetClipId = unscanned.id
                )
            )
            else -> items.add(
                PrePublishQaItem(
                    id = "sensitive_scan",
                    title = "敏感信息脱敏",
                    status = QaStatus.PASS,
                    detail = "入剪素材均已完成敏感信息启发式扫描。"
                )
            )
        }

        // 5) 竖屏画幅裁切风险
        val ratio = project?.aspectRatio.orEmpty()
        val isPortraitExport = ratio.contains("9_16") || ratio.contains("3_4")
        val hasWideShot = active.any { it.shotType.equals("WIDE", ignoreCase = true) }
        when {
            isPortraitExport && reframeModeName == "CENTER" && hasWideShot -> items.add(
                PrePublishQaItem(
                    id = "framing_crop",
                    title = "竖屏构图裁切",
                    status = QaStatus.WARN,
                    detail = "竖屏导出含远景镜头，当前为居中裁切，建议切至「主体跟随」。"
                )
            )
            isPortraitExport -> items.add(
                PrePublishQaItem(
                    id = "framing_crop",
                    title = "竖屏构图裁切",
                    status = QaStatus.PASS,
                    detail = "竖屏导出已开启「$reframeModeName」构图策略。"
                )
            )
            else -> items.add(
                PrePublishQaItem(
                    id = "framing_crop",
                    title = "竖屏构图裁切",
                    status = QaStatus.PASS,
                    detail = "当前导出画幅无需激进竖屏裁切。"
                )
            )
        }

        // 6) AI 辅助透明披露
        val hasAiContent = active.any { it.isAiStylized || it.voiceoverPath.isNotBlank() }
        when {
            hasAiContent && !aiDisclosureEnabled -> items.add(
                PrePublishQaItem(
                    id = "ai_disclosure",
                    title = "AI 辅助透明披露",
                    status = QaStatus.WARN,
                    detail = "工程含风格化卡片或合成配音，建议开启导出角标披露。"
                )
            )
            else -> items.add(
                PrePublishQaItem(
                    id = "ai_disclosure",
                    title = "AI 辅助透明披露",
                    status = QaStatus.PASS,
                    detail = if (aiDisclosureEnabled) "已开启透明披露标识。" else "无 AI 风格化或合成配音。"
                )
            )
        }

        val passCount = items.count { it.status == QaStatus.PASS }
        val warnCount = items.count { it.status == QaStatus.WARN }
        val blockCount = items.count { it.status == QaStatus.BLOCK }
        val overall = when {
            blockCount > 0 -> QaStatus.BLOCK
            warnCount > 0 -> QaStatus.WARN
            else -> QaStatus.PASS
        }
        val summary = when (overall) {
            QaStatus.PASS -> "6 项发布前体检全部通过，可放心导出成片。"
            QaStatus.WARN -> "通过 $passCount / ${items.size} 项，另有 $warnCount 项优化建议，不影响直接导出。"
            QaStatus.BLOCK -> "发现 $blockCount 项需优先修复的问题（$warnCount 项提示），建议处理后再导出。"
        }

        return PrePublishQaReport(
            items = items,
            overallStatus = overall,
            passCount = passCount,
            warnCount = warnCount,
            blockCount = blockCount,
            summaryText = summary
        )
    }

    private fun effectiveDurationMs(clip: ClipEntity): Long {
        val rawEnd = if (clip.trimEndMs > clip.trimStartMs) clip.trimEndMs else clip.durationMs
        val span = (rawEnd - clip.trimStartMs).coerceAtLeast(0L)
        val spd = clip.speed.coerceIn(0.25f, 4.0f)
        return (span / spd).roundToInt().toLong()
    }
}
