package com.cuelens.app.widget

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 桌面小组件纯 Kotlin 领域模型（无 Android 依赖，可 JVM 单测）。
 *
 * 设计目标：
 * - 5 款小组件共用同一份「本机事实快照」[WidgetHomeSnapshot]，由 ViewModel 在数据变化时写入；
 * - 尺寸分档、深浅色解析、刷新策略、签名去重、预览文案全部为确定性纯函数，便于单测；
 * - 不引入任何 OPPO / ColorOS 专有 SDK：所有能力均在 Android 标准 AppWidget + RemoteViews 范围内实现。
 */

/** 5 款桌面小组件。枚举名与 [CueLensWidgetRenderer] / Manifest 中的 Provider 一一对应。 */
enum class WidgetKind(
    val key: String,
    val providerSimpleName: String,
    val displayName: String,
    val pickerLabel: String,
    val pickerDescription: String,
    val supportsChecklistFocus: Boolean = false
) {
    QUICK(
        key = "quick",
        providerSimpleName = "CueLensQuickWidgetProvider",
        displayName = "随拍工作台",
        pickerLabel = "CueLens 随拍工作台",
        pickerDescription = "一键直达专业拍摄、AI 剪辑与语义相册；展示当前工程与分镜进度。"
    ),
    PROGRESS(
        key = "progress",
        providerSimpleName = "CueLensProgressWidgetProvider",
        displayName = "项目进度",
        pickerLabel = "CueLens 项目进度",
        pickerDescription = "圆环进度、下一镜缺口与补拍入口；展示当前项目的分镜覆盖与成片时长。"
    ),
    CHECKLIST(
        key = "checklist",
        providerSimpleName = "CueLensChecklistWidgetProvider",
        displayName = "待补拍与事实",
        pickerLabel = "CueLens 待补拍与事实",
        pickerDescription = "待补拍缺口与口述/画面事实核对状态，点击直接锁定补拍槽位或去核对。",
        supportsChecklistFocus = true
    ),
    STORY(
        key = "story",
        providerSimpleName = "CueLensStoryWidgetProvider",
        displayName = "章节金句",
        pickerLabel = "CueLens 章节金句",
        pickerDescription = "自动章节、口述/字幕金句摘录与最近成片；点击进入剪辑台或成片回执。"
    ),
    INSIGHTS(
        key = "insights",
        providerSimpleName = "CueLensInsightsWidgetProvider",
        displayName = "遥测评测",
        pickerLabel = "CueLens 遥测评测",
        pickerDescription = "本机端侧带宽节省、端侧时延 P50 与评测样本摘要，一键打开遥测或评测面板。"
    );

    companion object {
        fun fromKeySafe(raw: String?): WidgetKind? =
            entries.firstOrNull { it.key == raw || it.name == raw }

        fun fromProviderClassName(className: String?): WidgetKind? {
            val simple = className?.substringAfterLast('.')?.trim().orEmpty()
            return entries.firstOrNull { it.providerSimpleName == simple }
        }
    }
}

/** 每个小组件实例可独立配置的外观。 */
enum class WidgetAppearance(val key: String, val label: String, val hint: String) {
    FOLLOW_APP("follow_app", "跟随应用", "跟随应用内「外观模式」；应用为「跟随系统」时随系统深浅色切换"),
    LIGHT("light", "浅色", "始终使用 CueLens 简约浅色卡片"),
    DARK("dark", "深色", "始终使用 CueLens 暗夜深色卡片");

    companion object {
        fun fromKeySafe(raw: String?): WidgetAppearance = entries.firstOrNull { it.key == raw } ?: FOLLOW_APP
    }
}

/** 每组小组件实例可独立配置的刷新策略（在系统 AppWidget 周期内生效）。 */
enum class WidgetRefreshMode(val key: String, val label: String, val hint: String) {
    SMART("smart", "智能刷新（推荐）", "应用内数据变化时立即刷新；系统周期唤醒且内容未变化时跳过重复重绘"),
    PERIODIC("periodic", "跟随系统周期", "每次系统周期唤醒都重绘；内容未变化时仍会跳过重复写入，周期由桌面决定");

    companion object {
        fun fromKeySafe(raw: String?): WidgetRefreshMode = entries.firstOrNull { it.key == raw } ?: SMART
    }
}

/** 「待补拍与事实」组件的内容侧重（其他组件忽略此配置）。 */
enum class WidgetChecklistFocus(val key: String, val label: String, val hint: String) {
    ALL("all", "补拍 + 事实", "同时展示待补拍缺口与事实核对状态"),
    GAPS_ONLY("gaps", "仅待补拍", "只关注缺失镜头与画质偏低的补拍项"),
    FACTS_ONLY("facts", "仅事实核对", "只关注口述/画面事实的已核对、待核对与冲突待裁决状态");

    companion object {
        fun fromKeySafe(raw: String?): WidgetChecklistFocus = entries.firstOrNull { it.key == raw } ?: ALL
    }
}

/** 单个小组件实例的配置（存于 SharedPreferences，前缀隔离）。 */
data class WidgetConfig(
    val appearance: WidgetAppearance = WidgetAppearance.FOLLOW_APP,
    val refreshMode: WidgetRefreshMode = WidgetRefreshMode.SMART,
    val checklistFocus: WidgetChecklistFocus = WidgetChecklistFocus.ALL
) {
    /** 配置签名（用于判断是否需要重绘）。 */
    fun signaturePart(): String = "${appearance.key}|${refreshMode.key}|${checklistFocus.key}"
}

/** 远程视图尺寸分档：2×2 紧凑 / 4×2 宽幅 / 4×3 大号（更大尺寸复用大号并自适应拉伸）。 */
enum class WidgetLayoutTier(val key: String) {
    COMPACT("compact"),
    WIDE("wide"),
    LARGE("large")
}

/** 响应式布局的理想最小尺寸（dp）：Android 12+ 的 RemoteViews(Map<SizeF, RemoteViews>) 直接使用。 */
data class WidgetSizeSpec(
    val widthDp: Float,
    val heightDp: Float,
    val tier: WidgetLayoutTier
)

object WidgetLayoutPolicy {
    const val COMPACT_MIN_WIDTH_DP = 110f
    const val COMPACT_MIN_HEIGHT_DP = 110f
    const val WIDE_MIN_WIDTH_DP = 250f
    const val WIDE_MIN_HEIGHT_DP = 110f
    const val LARGE_MIN_WIDTH_DP = 250f
    const val LARGE_MIN_HEIGHT_DP = 160f
    /** Android 11 及以下按 options 手动选档时的大号高度阈值（略低于理想值，兼容不同桌面上报）。 */
    const val LEGACY_LARGE_HEIGHT_THRESHOLD_DP = 150f

    /** 5 款组件统一的三档规格（与各布局最小高度预算一致）。 */
    fun responsiveSpecs(kind: WidgetKind): List<WidgetSizeSpec> = listOf(
        WidgetSizeSpec(COMPACT_MIN_WIDTH_DP, COMPACT_MIN_HEIGHT_DP, WidgetLayoutTier.COMPACT),
        WidgetSizeSpec(WIDE_MIN_WIDTH_DP, WIDE_MIN_HEIGHT_DP, WidgetLayoutTier.WIDE),
        WidgetSizeSpec(LARGE_MIN_WIDTH_DP, LARGE_MIN_HEIGHT_DP, WidgetLayoutTier.LARGE)
    )

    /**
     * 根据桌面上报的可用宽高（dp）选择档位：
     * - 宽度达到 4 列（≥250dp）且高度达到 3 行（≥150dp）→ LARGE；
     * - 宽度达到 4 列 → WIDE；
     * - 其余（2 列、3 列等窄尺寸）→ COMPACT。
     */
    fun tierFor(widthDp: Float, heightDp: Float, kind: WidgetKind = WidgetKind.QUICK): WidgetLayoutTier {
        val w = if (widthDp.isFinite()) widthDp else 0f
        val h = if (heightDp.isFinite()) heightDp else 0f
        return when {
            w >= WIDE_MIN_WIDTH_DP && h >= LEGACY_LARGE_HEIGHT_THRESHOLD_DP -> WidgetLayoutTier.LARGE
            w >= WIDE_MIN_WIDTH_DP -> WidgetLayoutTier.WIDE
            else -> WidgetLayoutTier.COMPACT
        }
    }

    /** 从 AppWidgetManager options 的 min/max 宽高里取当前方向的可用尺寸（取较小值，避免横屏 max 值导致误判）。 */
    fun sizeFromOptions(minWidthDp: Int, minHeightDp: Int, maxWidthDp: Int, maxHeightDp: Int): Pair<Float, Float> {
        val candidatesW = listOf(minWidthDp, maxWidthDp).filter { it > 0 }
        val candidatesH = listOf(minHeightDp, maxHeightDp).filter { it > 0 }
        val width = if (candidatesW.isEmpty()) 0f else candidatesW.min().toFloat()
        val height = if (candidatesH.isEmpty()) 0f else candidatesH.min().toFloat()
        return width to height
    }
}

/** 刷新策略：是否调用 AppWidgetManager.updateAppWidget 重绘。 */
object WidgetRefreshPolicy {
    /**
     * @param force 配置变更 / 尺寸变化 / 手动重配时为 true，强制重绘；
     * @param mode 实例刷新型策略；
     * @param lastRenderedSignature 本进程内最近一次成功写入桌面的签名（进程重启后为 null，保证重启后首次必定重绘）；
     * @param newSignature 本次待绘制内容签名。
     */
    fun shouldRender(
        force: Boolean,
        mode: WidgetRefreshMode,
        lastRenderedSignature: String?,
        newSignature: String
    ): Boolean {
        if (force) return true
        if (mode == WidgetRefreshMode.PERIODIC) return true
        return lastRenderedSignature != newSignature
    }
}

/** 内容签名：快照 + 实例配置 + 深浅色 + 组件种类。用于智能刷新跳过重复写入。 */
object WidgetSignature {
    fun compute(
        kind: WidgetKind,
        snapshot: WidgetHomeSnapshot,
        config: WidgetConfig,
        isDark: Boolean
    ): String {
        val raw = buildString {
            append(kind.key).append('|')
            append(if (isDark) "dark" else "light").append('|')
            append(config.signaturePart()).append('|')
            append(snapshot.toJson())
        }
        return "${raw.hashCode().toUInt().toString(16)}-${raw.length}"
    }
}

/**
 * CueLens 视觉调色板在小组件（RemoteViews / Canvas）中的 ARGB 投影。
 * 数值与 ui/theme/Theme.kt 的 LightCuePalette / DarkCuePalette 一一对应，避免小组件出现另一套配色。
 */
data class WidgetPalette(
    val isDark: Boolean,
    val cardBackground: Int,
    val cardBorder: Int,
    val panelBackground: Int,
    val divider: Int,
    val inkPrimary: Int,
    val inkSecondary: Int,
    val inkMuted: Int,
    val primaryButtonBackground: Int,
    val primaryButtonText: Int,
    val accentButtonBackground: Int,
    val accentButtonText: Int,
    val secondaryButtonBackground: Int,
    val secondaryButtonBorder: Int,
    val secondaryButtonText: Int,
    val accentBlue: Int,
    val accentBlueSoft: Int,
    val accentEmeraldInk: Int,
    val accentAmberInk: Int,
    val accentCoralInk: Int,
    val accentViolet: Int
) {
    /** 进度环：未完成用 AccentBlue，100% 用 AccentEmeraldInk，与 CueStatus 语义一致。 */
    fun progressColor(percent: Int): Int =
        if (percent.coerceIn(0, 100) >= 100) accentEmeraldInk else accentBlue
}

object WidgetPalettes {
    val Light = WidgetPalette(
        isDark = false,
        cardBackground = 0xFFFFFFFF.toInt(),
        cardBorder = 0xFFE6E8EC.toInt(),
        panelBackground = 0xFFF8FAFC.toInt(),
        divider = 0xFFE6E8EC.toInt(),
        inkPrimary = 0xFF111318.toInt(),
        inkSecondary = 0xFF6B7280.toInt(),
        inkMuted = 0xFF9CA3AF.toInt(),
        primaryButtonBackground = 0xFF111318.toInt(),
        primaryButtonText = 0xFFFFFFFF.toInt(),
        accentButtonBackground = 0xFF2563EB.toInt(),
        accentButtonText = 0xFFFFFFFF.toInt(),
        secondaryButtonBackground = 0xFFF2F3F5.toInt(),
        secondaryButtonBorder = 0xFFE6E8EC.toInt(),
        secondaryButtonText = 0xFF111318.toInt(),
        accentBlue = 0xFF2563EB.toInt(),
        accentBlueSoft = 0xFFEFF6FF.toInt(),
        accentEmeraldInk = 0xFF047857.toInt(),
        accentAmberInk = 0xFFB45309.toInt(),
        accentCoralInk = 0xFFB91C1C.toInt(),
        accentViolet = 0xFF7C3AED.toInt()
    )

    val Dark = WidgetPalette(
        isDark = true,
        cardBackground = 0xFF161922.toInt(),
        cardBorder = 0xFF2A2F3D.toInt(),
        panelBackground = 0xFF1B1F2A.toInt(),
        divider = 0xFF2A2F3D.toInt(),
        inkPrimary = 0xFFF5F7FA.toInt(),
        inkSecondary = 0xFF9CA3AF.toInt(),
        inkMuted = 0xFF6B7280.toInt(),
        primaryButtonBackground = 0xFFF5F7FA.toInt(),
        primaryButtonText = 0xFF111318.toInt(),
        accentButtonBackground = 0xFF60A5FA.toInt(),
        accentButtonText = 0xFF111318.toInt(),
        secondaryButtonBackground = 0xFF202430.toInt(),
        secondaryButtonBorder = 0xFF2A2F3D.toInt(),
        secondaryButtonText = 0xFFF5F7FA.toInt(),
        accentBlue = 0xFF60A5FA.toInt(),
        accentBlueSoft = 0xFF17253D.toInt(),
        accentEmeraldInk = 0xFF34D399.toInt(),
        accentAmberInk = 0xFFFBBF24.toInt(),
        accentCoralInk = 0xFFFF5A50.toInt(),
        accentViolet = 0xFFB69DF8.toInt()
    )
}

object WidgetThemeResolver {
    /**
     * @param appearance 实例配置的外观
     * @param appThemeMode 应用设置中的 ThemeMode.name（SYSTEM / LIGHT / DARK）
     * @param systemNight 当前系统是否处于深色模式（uiMode & UI_MODE_NIGHT_YES != 0）
     */
    fun isDark(appearance: WidgetAppearance, appThemeMode: String?, systemNight: Boolean): Boolean =
        when (appearance) {
            WidgetAppearance.LIGHT -> false
            WidgetAppearance.DARK -> true
            WidgetAppearance.FOLLOW_APP -> when (appThemeMode?.uppercase(Locale.US)) {
                "DARK" -> true
                "LIGHT" -> false
                else -> systemNight
            }
        }

    fun resolve(appearance: WidgetAppearance, appThemeMode: String?, systemNight: Boolean): WidgetPalette =
        if (isDark(appearance, appThemeMode, systemNight)) WidgetPalettes.Dark else WidgetPalettes.Light
}

/** 小组件文案格式化（纯 Kotlin，统一中文数字 / 时间口径）。 */
object WidgetTextFormatter {
    fun formatDuration(durationMs: Long): String {
        val totalSec = (durationMs.coerceAtLeast(0L) / 1000.0).roundToInt()
        if (totalSec <= 0) return "0 秒"
        if (totalSec < 60) return "$totalSec 秒"
        val minutes = totalSec / 60
        val seconds = totalSec % 60
        return "$minutes 分 ${seconds.toString().padStart(2, '0')} 秒"
    }

    /** 章节时间码：m:ss，超过 1 小时为 h:mm:ss。 */
    fun formatClock(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L)) / 1000L
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun formatLatency(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        return if (safe >= 1000L) {
            String.format(Locale.US, "%.1f s", safe / 1000.0)
        } else {
            "$safe ms"
        }
    }

    fun formatPercent(value: Float): String {
        if (value.isNaN() || value.isInfinite()) return "—"
        return "${value.roundToInt().coerceIn(0, 100)}%"
    }

    fun formatSatisfaction(avg: Float?): String {
        if (avg == null || avg.isNaN()) return "—"
        return String.format(Locale.US, "%.1f/5", avg)
    }

    fun formatRelativeTime(timestampMs: Long, nowMs: Long): String {
        if (timestampMs <= 0L) return "尚未记录"
        val delta = (nowMs - timestampMs).coerceAtLeast(0L)
        val minute = 60_000L
        val hour = 60L * minute
        val day = 24L * hour
        return when {
            delta < minute -> "刚刚"
            delta < hour -> "${delta / minute} 分钟前"
            delta < day -> "${delta / hour} 小时前"
            delta < 7L * day -> "${delta / day} 天前"
            else -> SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(timestampMs))
        }
    }

    /** 文件名脱敏：仅保留文件名本身，不暴露本机完整路径。 */
    fun fileNameOnly(path: String?): String? {
        val raw = path?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return raw.substringAfterLast('/').substringAfterLast('\\').ifBlank { null }
    }

    fun truncate(text: String, maxLength: Int): String {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.length <= maxLength) return normalized
        if (maxLength <= 1) return normalized.take(maxLength.coerceAtLeast(0))
        return normalized.take(maxLength - 1).trimEnd() + "…"
    }
}
