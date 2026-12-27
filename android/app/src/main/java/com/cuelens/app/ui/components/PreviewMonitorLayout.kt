package com.cuelens.app.ui.components

/**
 * P04 手机剪辑台监视器（预览）叠层布局的纯逻辑，无 Android / Compose 运行时依赖，可 JVM 单测。
 *
 * 规则：
 * - 仅在「剪辑监视器」模式（bottomTransport：显示单段/整片切换、宽 ≥ 260dp、高 ≥ 140dp、非脱敏编辑）启用自动收起；
 * - 播放中自动收起次要控件（单段/整片切换、画幅 / LUT / 降噪 / 夹脸豁免提示 / 序号等成片信息 chip），点击画面唤回；
 * - 隐私状态（脱敏框数量 chip）、换画面提示（含「待补脱敏扫描（导出将被拦截）」与「返回原画面」）、
 *   AI 辅助角标、按住看原片、播放 / 暂停与双语字幕永不随自动收起而隐藏；
 * - 字幕行数按预览高度与字号收敛，保证双语字幕不压住顶部标识与底部一行主操作。
 */
enum class MonitorChrome {
    SEQUENCE_TOGGLE,
    HUD_INFO_CHIPS,
    SEQUENCE_BADGE,
    REPLACEMENT_PILL,
    PRIVACY_CHIP,
    AI_DISCLOSURE,
    HOLD_ORIGINAL,
    PLAY_PAUSE,
    CAPTION
}

object PreviewMonitorLayout {

    /** 自动收起时隐藏的次要控件集合；其余控件不得进入此集合。 */
    fun collapsesDuringPlayback(control: MonitorChrome): Boolean = when (control) {
        MonitorChrome.SEQUENCE_TOGGLE,
        MonitorChrome.HUD_INFO_CHIPS,
        MonitorChrome.SEQUENCE_BADGE -> true
        else -> false
    }

    /** 隐私 / 换画面 / AI 标识 / 主操作 / 字幕永不自动隐藏。 */
    fun isAlwaysVisible(control: MonitorChrome): Boolean = !collapsesDuringPlayback(control)

    /** 自动收起是否生效：仅剪辑监视器、播放中、非按住看原片、非脱敏编辑、且用户未点按唤回。 */
    fun autoCollapseApplies(
        isPlaying: Boolean,
        monitorMode: Boolean,
        holdingOriginal: Boolean,
        redactionEditMode: Boolean,
        chromeRevealed: Boolean
    ): Boolean = isPlaying && monitorMode && !holdingOriginal && !redactionEditMode && !chromeRevealed

    fun isVisible(
        control: MonitorChrome,
        isPlaying: Boolean,
        monitorMode: Boolean,
        holdingOriginal: Boolean,
        redactionEditMode: Boolean,
        chromeRevealed: Boolean
    ): Boolean = !(
        collapsesDuringPlayback(control) &&
            autoCollapseApplies(isPlaying, monitorMode, holdingOriginal, redactionEditMode, chromeRevealed)
        )

    /**
     * 监视器中双语字幕的行数上限（中英文同取该值）。短屏或换画面提示出现时退回单行（超出省略），
     * 确保字幕顶边低于顶部切换行 / 换画面提示，底边高于「按住看原片 / 播放暂停 / AI 辅助」一行。
     */
    fun captionMaxLines(
        previewHeightDp: Int,
        fontScale: Float,
        hasReplacementPill: Boolean,
        redactionEditMode: Boolean = false
    ): Int {
        if (redactionEditMode) return 1
        val topInset = topChromeInsetDp(fontScale, hasReplacementPill)
        val bottomInset = 50f
        val room = previewHeightDp - topInset - bottomInset
        return if (room >= 72f * fontScale.coerceAtLeast(1f)) 2 else 1
    }

    /**
     * 顶部标识占用到的最低位置（dp），与 [captionMaxLines] 同一口径：
     * - 单段/整片切换行：10dp 外边距 + 48dp 最小触控高度 = 58dp（不随字号变化）；
     * - 换画面提示：位于 62dp 处，按最坏的 2 行（含「待补脱敏扫描」警示）估算 2×11sp×字号 + 4dp 内边距 + 2dp 间距。
     */
    fun topChromeInsetDp(fontScale: Float, hasReplacementPill: Boolean): Float {
        val scale = fontScale.coerceAtLeast(1f)
        return if (hasReplacementPill) 62f + 22f * scale + 2f else 58f
    }

    /** 换画面提示在剪辑监视器中的顶部位置（紧贴单段/整片切换行的 48dp 触控区下方）。 */
    fun replacementPillTopDp(@Suppress("UNUSED_PARAMETER") fontScale: Float): Int = 62

    /** 监视器内脱敏状态 chip 文案：窄屏 / 大字号用紧凑单行，避免折行压到字幕。 */
    fun privacyChipLabel(regionCount: Int, autoSensitiveCount: Int, compact: Boolean): String = when {
        autoSensitiveCount > 0 && compact -> "脱敏×$regionCount·自动$autoSensitiveCount"
        autoSensitiveCount > 0 -> "脱敏 ×$regionCount（敏感自动 $autoSensitiveCount）"
        compact -> "脱敏×$regionCount"
        else -> "手动脱敏 ×$regionCount"
    }
}
