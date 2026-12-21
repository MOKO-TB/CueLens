package com.cuelens.app.storydoc

/**
 * 故事稿段落角色。
 */
enum class StoryDocRole(val label: String) {
    A_ROLL_VOICE("口播主线"),
    B_ROLL_VISUAL("画面空镜")
}

/**
 * 段落衔接切法。
 */
enum class StoryDocCutMode(
    val label: String,
    val jCutLeadMs: Long,
    val lCutTailMs: Long
) {
    HARD_CUT("直切", 0L, 0L),
    J_CUT("J-Cut 声先入", 450L, 0L),
    L_CUT("L-Cut 声延后", 0L, 550L)
}

/**
 * 故事稿可重排段落。
 */
data class StoryDocBlock(
    val clipId: Long,
    val orderIndex: Int,
    val role: StoryDocRole,
    val title: String,
    val textSnippet: String,
    val durationMs: Long,
    val includeInEdit: Boolean,
    val userLocked: Boolean,
    val cutMode: StoryDocCutMode = StoryDocCutMode.HARD_CUT
)

data class StoryDocPlan(
    val blocks: List<StoryDocBlock>,
    val notice: String = ""
) {
    val totalIncludedDurationMs: Long
        get() = blocks.filter { it.includeInEdit }.sumOf { it.durationMs }

    val includedCount: Int
        get() = blocks.count { it.includeInEdit }
}

data class StoryDocApplyResult(
    val updatedClips: List<com.cuelens.app.data.ClipEntity>,
    val jlCutCount: Int,
    val includedCount: Int,
    val summary: String
)

/**
 * 四幕式自适应程序配乐情绪预设（纯 Kotlin DSP 波形合成，免版权、零联网）。
 */
enum class AdaptiveBgmMood(
    val label: String,
    val bpm: Int,
    val baseFreqHz: Double
) {
    GUIDE("叙事轻律", 104, 220.0),   // A3
    DIARY("温暖日记", 82, 196.0),    // G3
    HUMOR("轻快跳跃", 118, 261.63)   // C4
}
