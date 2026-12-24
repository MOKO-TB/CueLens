package com.cuelens.app.actioncut

import com.cuelens.app.data.ClipEntity
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 动势顺剪引擎（Match-on-Action，纯 Kotlin 确定性规则 + SAD 帧差工具，非 AI 模型）。
 *
 * - 解析片段备注里的 `[运镜·类型·丝滑分]` 标签（由 CameraMovementEngine 生成）并结合
 *   Ken Burns、景别、稳定性逆值与波形首尾能量，估算主运动方向与边界动势。
 * - 在相邻两镜动势同向或接近时，推荐略微裁掉起止静止缓冲帧，在动作中段顺剪衔接。
 * - 提供纯 JVM 的 `estimateFrameDeltaEnergy(prevLuma, currLuma)` 供帧提取层复用。
 */
object ActionCutEngine {
    private const val MIN_REMAINING_MS = 1200L
    private const val ACTION_OVERLAP_TRIM_MS = 280L

    fun analyze(clips: List<ClipEntity>): ActionCutReport {
        val active = clips
            .filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }))

        if (active.size < 2) {
            return ActionCutReport(
                pairs = emptyList(),
                avgContinuityScore = if (active.isEmpty()) 0 else 100,
                reorderSuggestions = emptyList(),
                actionCutCandidateCount = 0,
                summaryText = "至少需要 2 段入剪片段才能评估动势顺剪衔接。"
            )
        }

        val dirs = active.map { estimateDirection(it) }
        val energies = active.map { estimateMotionEnergy(it) }
        val pairs = mutableListOf<ActionCutPair>()

        for (i in 0 until active.size - 1) {
            val from = active[i]
            val to = active[i + 1]
            val d1 = dirs[i]
            val d2 = dirs[i + 1]
            val e1 = energies[i]
            val e2 = energies[i + 1]

            val dirScore = directionCompatibility(d1, d2)
            val energyMatch = (1f - abs(e1 - e2)).coerceIn(0f, 1f)
            val continuity = (dirScore * 0.65f + energyMatch * 35f).roundToInt().coerceIn(0, 100)
            val isMatch = d1 != MotionDirection.STATIC && d2 != MotionDirection.STATIC && continuity >= 72

            val fromRawEnd = if (from.trimEndMs > from.trimStartMs) from.trimEndMs else from.durationMs
            val fromSpan = fromRawEnd - from.trimStartMs
            val toRawEnd = if (to.trimEndMs > to.trimStartMs) to.trimEndMs else to.durationMs
            val toSpan = toRawEnd - to.trimStartMs

            val canTrimFrom = isMatch && !from.userLocked && fromSpan > MIN_REMAINING_MS + ACTION_OVERLAP_TRIM_MS
            val canTrimTo = isMatch && !to.userLocked && toSpan > MIN_REMAINING_MS + ACTION_OVERLAP_TRIM_MS

            val sugFromEnd = if (canTrimFrom) (fromRawEnd - ACTION_OVERLAP_TRIM_MS).coerceAtLeast(from.trimStartMs + MIN_REMAINING_MS) else null
            val sugToStart = if (canTrimTo) (to.trimStartMs + ACTION_OVERLAP_TRIM_MS).coerceAtMost(toRawEnd - MIN_REMAINING_MS) else null

            val note = when {
                isMatch && (canTrimFrom || canTrimTo) ->
                    "同向动势衔接（${d1.label}→${d2.label}），建议收尾/起手各切 0.28s 顺剪"
                isMatch && (from.userLocked || to.userLocked) ->
                    "同向动势衔接良好（已锁定片段自动保护，不自动改裁剪）"
                d1 == MotionDirection.STATIC && d2 == MotionDirection.STATIC ->
                    "两镜均偏静止，可硬切或加 0.36s 柔光叠化"
                else ->
                    "运动方向跨度较大（${d1.label}→${d2.label}），建议穿插特写或静止过渡镜"
            }

            pairs.add(
                ActionCutPair(
                    fromClipId = from.id,
                    toClipId = to.id,
                    fromLabel = shortLabel(from),
                    toLabel = shortLabel(to),
                    fromDirection = d1,
                    toDirection = d2,
                    continuityScore = continuity,
                    isSmoothMatch = isMatch,
                    suggestedFromTrimEndMs = sugFromEnd,
                    suggestedToTrimStartMs = sugToStart,
                    canAutoTrimFrom = canTrimFrom,
                    canAutoTrimTo = canTrimTo,
                    note = note
                )
            )
        }

        val reorderSuggestions = buildReorderSuggestions(active, dirs)
        val avg = pairs.map { it.continuityScore }.average().roundToInt().coerceIn(0, 100)
        val actionable = pairs.count { it.canAutoTrimFrom || it.canAutoTrimTo }
        val summary = when {
            actionable > 0 ->
                "平均动势连贯分 $avg：发现 $actionable 处可一键动作中段顺剪的切口。"
            reorderSuggestions.isNotEmpty() ->
                "平均动势连贯分 $avg：检测到 ${reorderSuggestions.size} 段可与同向镜头相邻重排以提升顺滑度。"
            else ->
                "平均动势连贯分 $avg：相邻切口衔接整体合理。"
        }

        return ActionCutReport(
            pairs = pairs,
            avgContinuityScore = avg,
            reorderSuggestions = reorderSuggestions,
            actionCutCandidateCount = actionable,
            summaryText = summary
        )
    }

    /** 估算单段主运动方向。 */
    fun estimateDirection(clip: ClipEntity): MotionDirection {
        val note = clip.voiceNote
        // 优先使用真实陀螺仪运镜教练写入的标签
        val match = Regex("\\[运镜·([^·\\]]+)").find(note)?.groupValues?.getOrNull(1)
        if (match != null) {
            when {
                match.contains("横摇") -> return MotionDirection.PAN_HORIZONTAL
                match.contains("俯仰") -> return MotionDirection.TILT_VERTICAL
                match.contains("推拉") || match.contains("跟拍") -> return MotionDirection.PUSH_PULL
                match.contains("环绕") -> return MotionDirection.ORBIT
                match.contains("静止") -> return MotionDirection.STATIC
            }
        }
        // 次选 Ken Burns 与景别 / 稳定性代理
        when {
            clip.kenBurnsMode.contains("ZOOM") -> return MotionDirection.PUSH_PULL
            clip.kenBurnsMode.contains("PAN") -> return MotionDirection.PAN_HORIZONTAL
        }
        return when {
            clip.shotType.equals("TRANSITION", ignoreCase = true) -> MotionDirection.PUSH_PULL
            clip.stabilityScore < 72 -> MotionDirection.PAN_HORIZONTAL
            clip.stabilityScore >= 90 -> MotionDirection.STATIC
            else -> MotionDirection.PUSH_PULL
        }
    }

    /** 估算单段整体动势强度（0..1）。 */
    fun estimateMotionEnergy(clip: ClipEntity): Float {
        val stabInv = ((100 - clip.stabilityScore).coerceIn(0, 60) / 60f) * 0.55f
        val speedFactor = ((clip.speed - 0.5f) / 1.5f).coerceIn(0f, 1f) * 0.30f
        val transBonus = if (clip.shotType.equals("TRANSITION", ignoreCase = true)) 0.15f else 0f
        return (stabInv + speedFactor + transBonus).coerceIn(0f, 1f)
    }

    /** 纯 JVM SAD 帧差归一化动势能量（0..1），可用于离线帧提取器。 */
    fun computeSadEnergy(prevLuma: ByteArray, currLuma: ByteArray): Float {
        val n = minOf(prevLuma.size, currLuma.size)
        if (n == 0) return 0f
        var sum = 0L
        for (i in 0 until n) {
            val a = prevLuma[i].toInt() and 0xFF
            val b = currLuma[i].toInt() and 0xFF
            sum += abs(a - b)
        }
        return (sum.toFloat() / (n * 48f)).coerceIn(0f, 1f)
    }

    private fun directionCompatibility(a: MotionDirection, b: MotionDirection): Float {
        if (a == b) return if (a == MotionDirection.STATIC) 80f else 100f
        val pair = setOf(a, b)
        return when {
            pair == setOf(MotionDirection.PAN_HORIZONTAL, MotionDirection.ORBIT) -> 84f
            pair == setOf(MotionDirection.PUSH_PULL, MotionDirection.ORBIT) -> 76f
            pair == setOf(MotionDirection.STATIC, MotionDirection.TILT_VERTICAL) -> 60f
            a == MotionDirection.STATIC || b == MotionDirection.STATIC -> 58f
            else -> 42f
        }
    }

    private fun buildReorderSuggestions(
        active: List<ClipEntity>,
        dirs: List<MotionDirection>
    ): List<ActionReorderSuggestion> {
        val suggestions = mutableListOf<ActionReorderSuggestion>()
        for (i in 0 until active.size - 2) {
            val dA = dirs[i]
            val dB = dirs[i + 1]
            val dC = dirs[i + 2]
            if (dA != MotionDirection.STATIC && dA == dC && dB != dA && !active[i + 1].userLocked) {
                suggestions.add(
                    ActionReorderSuggestion(
                        clipId = active[i + 2].id,
                        label = shortLabel(active[i + 2]),
                        direction = dC,
                        reason = "与第 ${i + 1} 镜同为「${dA.label}」，建议前移相邻排列形成连续动势"
                    )
                )
            }
        }
        return suggestions.take(3)
    }

    private fun shortLabel(clip: ClipEntity): String {
        val cleaned = clip.voiceNote
            .replace(Regex("\\[[^\\]]+\\]"), "")
            .trim()
            .take(10)
        return cleaned.ifBlank { "镜头 #${clip.timelineOrder + 1}" }
    }
}
