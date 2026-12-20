package com.cuelens.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

/**
 * 5 款 CueLens 桌面小组件的公共 Provider 基类（Android 标准 AppWidgetProvider）：
 * - onUpdate：按本实例配置与快照签名刷新；Android 12+ 下发三档 sized RemoteViews，旧系统按尺寸 options 选档；
 * - onAppWidgetOptionsChanged：用户拖动调整大小时强制重绘，保证 2×2 / 4×2 / 4×3 档位即时切换；
 * - onDeleted：清理实例配置与进程内签名缓存；
 * - 不注册任何 ColorOS / OPPO 专有 Receiver、Service 或 SDK 组件。
 */
abstract class CueLensWidgetProviderBase(private val kind: WidgetKind) : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { widgetId ->
            CueLensWidgetUpdater.updateWidget(
                context = context,
                widgetId = widgetId,
                kind = kind,
                force = false,
                manager = appWidgetManager
            )
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        CueLensWidgetUpdater.updateWidget(
            context = context,
            widgetId = appWidgetId,
            kind = kind,
            force = true,
            manager = appWidgetManager
        )
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { widgetId ->
            CueLensWidgetUpdater.deleteWidgetState(context, widgetId)
        }
    }
}

/** 项目进度：圆环进度 + 下一镜 + 补拍入口。 */
class CueLensProgressWidgetProvider : CueLensWidgetProviderBase(WidgetKind.PROGRESS)

/** 待补拍与事实：待补拍缺口 + 口述/画面事实核对状态。 */
class CueLensChecklistWidgetProvider : CueLensWidgetProviderBase(WidgetKind.CHECKLIST)

/** 章节金句：自动章节 + 真实字幕/口述摘录 + 最近成片。 */
class CueLensStoryWidgetProvider : CueLensWidgetProviderBase(WidgetKind.STORY)

/** 遥测评测：端侧带宽节省、时延 P50 与评测样本摘要。 */
class CueLensInsightsWidgetProvider : CueLensWidgetProviderBase(WidgetKind.INSIGHTS)
