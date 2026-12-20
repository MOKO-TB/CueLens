package com.cuelens.app.command

/** 槽位解析用的轻量视图（由取景页从 ShotSlotEntity 映射，保持纯 Kotlin 可单测）。 */
data class VoiceSlotOption(
    val id: Long,
    val title: String,
    val orderIndex: Int,
    val isCompleted: Boolean = false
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
 * 纯 Kotlin 槽位目标解析：回答“当前槽位”指哪一个，与顶栏 HUD 的展示口径保持一致：
 * 1) 已锁定槽位 → 锁定它（再说一次即解锁）；
 * 2) AI 实时导演当前匹配的槽位标题；
 * 3) 缺口雷达建议的下一镜槽位标题（“自由补充高光镜头”等无对应槽位的占位标题会自动跳过）；
 * 4) 兜底：按 orderIndex 排序的第一个未完成槽位；全部完成则取第一个槽位；
 * 5) 没有任何槽位时返回 null（不执行锁定，仅提示）。
 */
object VoiceCommandTargetResolver {

    fun resolveLockTarget(
        slots: List<VoiceSlotOption>,
        lockedSlotId: Long? = null,
        liveDirectorMatchedTitle: String? = null,
        gapRadarSuggestedTitle: String? = null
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
        matchByTitle(ordered, gapRadarSuggestedTitle, "缺口雷达建议的下一镜槽位")?.let { return it }

        val fallback = ordered.firstOrNull { !it.isCompleted } ?: ordered.first()
        return VoiceLockTarget(
            slotId = fallback.id,
            title = fallback.title,
            willUnlock = false,
            basis = if (!fallback.isCompleted) "首个未完成槽位" else "首个槽位（全部已完成）"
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
