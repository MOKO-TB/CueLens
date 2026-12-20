package com.cuelens.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import java.util.concurrent.ConcurrentHashMap

/** 兼容旧版调用方的精简快照（由完整 [WidgetHomeSnapshot] 派生，不再单独持久化）。 */
data class WidgetSnapshot(
    val projectTitle: String,
    val subtitle: String,
    val clipCount: Int,
    val slotProgressText: String
)

/**
 * 小组件数据与刷新协调器：
 * - 持久化：快照 JSON + 兼容旧版的 4 个标量键都在既有 `cuelens_widget_state` 偏好文件内（隐私数据盘点 / 一键清除自动覆盖）；
 * - 刷新：数据变化后刷新全部 5 款组件；Android 12+ 下发 sized RemoteViews，旧系统按 options 选档；
 * - 省电：智能刷新模式下，本进程内已绘制且签名未变化时跳过重复 updateAppWidget IPC；进程重启后首次必定重绘。
 */
object CueLensWidgetUpdater {
    private const val PREF_NAME = "cuelens_widget_state"
    private const val KEY_TITLE = "project_title"
    private const val KEY_SUBTITLE = "project_subtitle"
    private const val KEY_CLIPS = "clip_count"
    private const val KEY_PROGRESS = "slot_progress"
    private const val KEY_HOME_JSON = "home_snapshot_json"

    private val lastRenderedSignatures = ConcurrentHashMap<Int, String>()

    // ------------------------------------------------------------------
    // 快照读写
    // ------------------------------------------------------------------

    /** 新主路径：ViewModel 数据变化时写入完整快照，并刷新桌面上的全部小组件。 */
    fun syncWidgetSnapshot(context: Context, snapshot: WidgetHomeSnapshot) {
        runCatching {
            persist(context, snapshot)
            refreshAllWidgets(context)
        }
    }

    /**
     * 兼容旧版 4 参数入口（全部清除数据后重置桌面快照时仍会被调用）。
     * 重置场景（默认标题 + 0 段 + 0/0 槽位）写入完整空快照，其余场景在现有快照基础上更新对应字段。
     */
    fun syncWidgetSnapshot(
        context: Context,
        projectTitle: String,
        clipCount: Int,
        completedSlots: Int,
        totalSlots: Int
    ) {
        runCatching {
            val now = System.currentTimeMillis()
            val safeTitle = projectTitle.trim().ifBlank { WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE }
            val isReset = safeTitle == WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE &&
                clipCount <= 0 && completedSlots <= 0 && totalSlots <= 0
            val snapshot = if (isReset) {
                WidgetHomeSnapshot.empty(now)
            } else {
                val base = loadHomeSnapshot(context)
                val covered = completedSlots.coerceIn(0, totalSlots.coerceAtLeast(0))
                val total = totalSlots.coerceAtLeast(0)
                base.copy(
                    updatedAtMs = now,
                    projectTitle = safeTitle,
                    clipCount = clipCount.coerceAtLeast(0),
                    includedClipCount = clipCount.coerceAtLeast(0),
                    coveredSlots = covered,
                    totalSlots = total,
                    completionPercent = if (total > 0) (covered * 100 / total).coerceIn(0, 100) else 0
                )
            }
            persist(context, snapshot)
            refreshAllWidgets(context)
        }
    }

    /** 全部本地数据清除后调用：清空偏好后把桌面组件重置为空工程状态。 */
    fun resetAfterWipe(context: Context) {
        syncWidgetSnapshot(context, WidgetHomeSnapshot.empty(System.currentTimeMillis()))
    }

    fun loadHomeSnapshot(context: Context): WidgetHomeSnapshot {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY_HOME_JSON, null)
        WidgetHomeSnapshot.fromJson(json)?.let { return it }
        return WidgetHomeSnapshot.fromLegacy(
            projectTitle = prefs.getString(KEY_TITLE, null),
            clips = prefs.getInt(KEY_CLIPS, 0),
            progressText = prefs.getString(KEY_PROGRESS, null)
        )
    }

    /** 旧版精简快照读取（保留给兼容调用方）。 */
    fun loadSnapshot(context: Context): WidgetSnapshot {
        val home = loadHomeSnapshot(context)
        val quick = WidgetContentBuilder.quick(home)
        return WidgetSnapshot(
            projectTitle = home.projectTitle.ifBlank { WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE },
            subtitle = quick.subtitle,
            clipCount = home.clipCount,
            slotProgressText = quick.badge
        )
    }

    private fun persist(context: Context, snapshot: WidgetHomeSnapshot) {
        val quick = WidgetContentBuilder.quick(snapshot)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HOME_JSON, snapshot.toJson())
            .putString(KEY_TITLE, snapshot.projectTitle.ifBlank { WidgetHomeSnapshot.DEFAULT_PROJECT_TITLE })
            .putString(KEY_SUBTITLE, quick.subtitle)
            .putInt(KEY_CLIPS, snapshot.clipCount.coerceAtLeast(0))
            .putString(KEY_PROGRESS, quick.badge)
            .apply()
    }

    // ------------------------------------------------------------------
    // 每实例配置（外观 / 刷新策略 / 待办侧重）
    // ------------------------------------------------------------------

    fun loadConfig(context: Context, widgetId: Int): WidgetConfig {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val prefix = configPrefix(widgetId)
        return WidgetConfig(
            appearance = WidgetAppearance.fromKeySafe(prefs.getString(prefix + KEY_CFG_APPEARANCE, null)),
            refreshMode = WidgetRefreshMode.fromKeySafe(prefs.getString(prefix + KEY_CFG_REFRESH, null)),
            checklistFocus = WidgetChecklistFocus.fromKeySafe(prefs.getString(prefix + KEY_CFG_FOCUS, null))
        )
    }

    fun saveConfig(context: Context, widgetId: Int, config: WidgetConfig) {
        val prefix = configPrefix(widgetId)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(prefix + KEY_CFG_APPEARANCE, config.appearance.key)
            .putString(prefix + KEY_CFG_REFRESH, config.refreshMode.key)
            .putString(prefix + KEY_CFG_FOCUS, config.checklistFocus.key)
            .apply()
        lastRenderedSignatures.remove(widgetId)
    }

    fun deleteConfig(context: Context, widgetId: Int) {
        val prefix = configPrefix(widgetId)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(prefix + KEY_CFG_APPEARANCE)
            .remove(prefix + KEY_CFG_REFRESH)
            .remove(prefix + KEY_CFG_FOCUS)
            .apply()
    }

    // ------------------------------------------------------------------
    // 刷新与渲染
    // ------------------------------------------------------------------

    fun refreshAllWidgets(context: Context) {
        WidgetKind.entries.forEach { kind ->
            updateAllForKind(context, kind, force = false)
        }
    }

    fun updateAllForKind(context: Context, kind: WidgetKind, force: Boolean = false) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = runCatching {
            manager.getAppWidgetIds(ComponentName(context, providerClassFor(kind)))
        }.getOrDefault(IntArray(0))
        ids.forEach { widgetId -> updateWidgetInternal(context, manager, widgetId, kind, force) }
    }

    fun updateWidget(
        context: Context,
        widgetId: Int,
        kind: WidgetKind,
        force: Boolean = false,
        manager: AppWidgetManager? = null
    ) {
        val mgr = manager ?: AppWidgetManager.getInstance(context) ?: return
        updateWidgetInternal(context, mgr, widgetId, kind, force)
    }

    private fun updateWidgetInternal(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int,
        kind: WidgetKind,
        force: Boolean
    ) {
        runCatching {
            val config = loadConfig(context, widgetId)
            val home = loadHomeSnapshot(context)
            val systemNight = isSystemNight(context)
            val isDark = WidgetThemeResolver.isDark(config.appearance, home.appThemeMode, systemNight)
            val palette = if (isDark) WidgetPalettes.Dark else WidgetPalettes.Light
            val signature = WidgetSignature.compute(kind, home, config, isDark)
            val shouldRender = WidgetRefreshPolicy.shouldRender(
                force = force,
                mode = config.refreshMode,
                lastRenderedSignature = lastRenderedSignatures[widgetId],
                newSignature = signature
            )
            if (!shouldRender) return

            val remoteViews = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                CueLensWidgetRenderer.buildSizedRemoteViews(context, widgetId, kind, home, config, palette)
            } else {
                val options = runCatching { manager.getAppWidgetOptions(widgetId) }.getOrNull()
                val (widthDp, heightDp) = if (options != null) {
                    WidgetLayoutPolicy.sizeFromOptions(
                        options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0),
                        options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0),
                        options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0),
                        options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
                    )
                } else {
                    250f to 110f
                }
                val tier = WidgetLayoutPolicy.tierFor(widthDp, heightDp, kind)
                CueLensWidgetRenderer.buildTierRemoteViews(context, widgetId, kind, tier, home, config, palette)
            }
            manager.updateAppWidget(widgetId, remoteViews)
            lastRenderedSignatures[widgetId] = signature
        }
    }

    fun deleteWidgetState(context: Context, widgetId: Int) {
        lastRenderedSignatures.remove(widgetId)
        deleteConfig(context, widgetId)
    }

    fun isSystemNight(context: Context): Boolean {
        val uiMode = context.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun configPrefix(widgetId: Int): String = "widget_cfg_${widgetId}_"

    private const val KEY_CFG_APPEARANCE = "appearance"
    private const val KEY_CFG_REFRESH = "refresh_mode"
    private const val KEY_CFG_FOCUS = "checklist_focus"
}

/** 小组件种类 → AppWidgetProvider 类映射。 */
internal fun providerClassFor(kind: WidgetKind): Class<out AppWidgetProvider> = when (kind) {
    WidgetKind.QUICK -> CueLensQuickWidgetProvider::class.java
    WidgetKind.PROGRESS -> CueLensProgressWidgetProvider::class.java
    WidgetKind.CHECKLIST -> CueLensChecklistWidgetProvider::class.java
    WidgetKind.STORY -> CueLensStoryWidgetProvider::class.java
    WidgetKind.INSIGHTS -> CueLensInsightsWidgetProvider::class.java
}


