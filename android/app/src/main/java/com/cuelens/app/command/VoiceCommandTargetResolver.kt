package com.cuelens.app.command

/**
 * 槽位解析用的轻量视图（由取景页从 ShotSlotEntity 与统一引擎结果映射，保持纯 Kotlin 可单测）。
 *
 * 任务卡 02 起不再用 `isCompleted` 判断「未完成」：取景页会把 [com.cuelens.app.edge.ShotGoalEngine] 的
 * [com.cuelens.app.model.GapRadarState.coveredSlotIds] / `confirmedSlotIds` 映射到 [covered] / [confirmed]。
 * [isCompleted] 仅保留给旧调用方兼容。
 */
data class VoiceSlotOption(
    val id: Long,
    val title: String,
    val orderIndex: Int,
    val isCompleted: Boolean = false,
    /** 统一引擎口径：有可用素材（目标已确认或可用候选）。默认沿用 [isCompleted] 兼容旧调用。 */
    val covered: Boolean = isCompleted,
    /** 统一引擎口径：目标已确认。默认沿用 [isCompleted] 兼容旧调用。 */
    val confirmed: Boolean = isCompleted
)

/**
 * 「锁定槽位」口令的目标解析结果。
 *
 * [willUnlock] 为 true 表示当前已经锁定该槽位，再次执行口令会切换为解锁
 * （与手动点槽位胶囊 / 顶栏锁定胶囊的开关语义一致）。
 */
data class VoiceLockTarget(
    val slotId: Long,
    val title: String,
    val willUnlock: Boolean,
    val basis: String
)

/**
 * 纯 Kotlin 槽位目标解析：回答“当前槽位”指哪一个，与手机 / 平板 / 耳机 / 遥控 / 首页 / 收工检查同源：
 * 1) 已锁定槽位 → 锁定它（再说一次即解锁）；
 * 2) AI 实时导演当前匹配的槽位标题；
 * 3) 统一引擎给出的「下一镜」（[unifiedNextSlotId]）：已锁定时是下一个未完成目标，无缺口时是可选补拍槽位；
 * 4) 旧口径：缺口雷达建议的下一镜槽位标题（“自由补充高光镜头”等无对应槽位的占位标题会自动跳过）；
 * 5) 兜底：按 orderIndex 排序的第一个未覆盖（`!covered`）槽位；全部覆盖则取第一个槽位；
 * 6) 没有任何槽位时返回 null（不执行锁定，仅提示）。
 */
object VoiceCommandTargetResolver {

    fun resolveLockTarget(
        slots: List<VoiceSlotOption>,
        lockedSlotId: Long? = null,
        liveDirectorMatchedTitle: String? = null,
        gapRadarSuggestedTitle: String? = null,
        unifiedNextSlotId: Long? = null,
        unifiedNextIsOptionalRetake: Boolean = false,
        unifiedNextBasisLabel: String? = null
    ): VoiceLockTarget? {
        if (slots.isEmpty()) return null
        val ordered = slots.sortedWith(compareBy<VoiceSlotOption> { it.orderIndex }.thenBy { it.id })

        if (lockedSlotId != null) {
            ordered.firstOrNull { it.id == lockedSlotId }?.let { slot ->
                return VoiceLockTarget(
                    slotId = slot.id,
                    title = slot.title,
                    willUnlock = true,
                    basis = "当前已锁定槽位（再执行一次即解锁）"
                )
            }
        }

        matchByTitle(ordered, liveDirectorMatchedTitle, "AI 实时导演当前匹配槽位")?.let { return it }

        // 任务卡 02：统一引擎的下一镜（与手机 / 平板 / 耳机 / 局域网遥控 / 首页 / 收工检查读取同一份结果）。
        if (unifiedNextSlotId != null) {
            ordered.firstOrNull { it.id == unifiedNextSlotId }?.let { slot ->
                val label = unifiedNextBasisLabel?.trim().orEmpty()
                val basis = when {
                    unifiedNextIsOptionalRetake -> {
                        val prefix = label.ifBlank { "无必需缺口，进入可选补拍" }
                        if (prefix.contains("可选补拍")) prefix else "$prefix（可选补拍）"
                    }
                    label.isNotBlank() -> label
                    else -> "统一下一镜：分镜计划中还缺少这个目标"
                }
                return VoiceLockTarget(
                    slotId = slot.id,
                    title = slot.title,
                    willUnlock = false,
                    basis = basis
                )
            }
        }

        matchByTitle(ordered, gapRadarSuggestedTitle, "缺口雷达建议的下一镜槽位")?.let { return it }

        // 统一口径（covered）与旧口径（isCompleted）都视为已完成：兼容只填了 isCompleted 的旧调用方。
        val incomplete = ordered.firstOrNull { !it.covered && !it.isCompleted }
        val fallback = incomplete ?: ordered.first()
        return VoiceLockTarget(
            slotId = fallback.id,
            title = fallback.title,
            willUnlock = false,
            basis = if (incomplete != null) "首个未完成槽位" else "首个槽位（全部已完成）"
        )
    }

    private fun matchByTitle(
        ordered: List<VoiceSlotOption>,
        titleCandidate: String?,
        basis: String
    ): VoiceLockTarget? {
        val title = titleCandidate?.trim().orEmpty()
        if (title.isEmpty()) return null
        val slot = ordered.firstOrNull { it.title.trim() == title } ?: return null
        return VoiceLockTarget(
            slotId = slot.id,
            title = slot.title,
            willUnlock = false,
            basis = basis
        )
    }
}
