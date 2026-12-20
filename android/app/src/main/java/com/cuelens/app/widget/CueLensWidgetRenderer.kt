package com.cuelens.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.cuelens.app.MainActivity
import com.cuelens.app.R

/**
 * RemoteViews 渲染层（Android 依赖集中在此）：
 * - 纯文案 / 动作由 [WidgetContentBuilder] 生成，本类只负责选布局、套调色板、绑点击与进度环位图；
 * - Android 12+ 用 sized RemoteViews 提供三档响应式布局；Android 11 及以下按 options 手动选档；
 * - 全部点击均为显式 PendingIntent 指向 MainActivity，并携带 cuelens://widget/open Deep Link 与旧版 extra，不依赖 ColorOS 专有组件。
 */
internal object CueLensWidgetRenderer {

    private val metricCaptionIds = intArrayOf(
        R.id.widget_metric_1_caption,
        R.id.widget_metric_2_caption,
        R.id.widget_metric_3_caption,
        R.id.widget_metric_4_caption
    )
    private val metricValueIds = intArrayOf(
        R.id.widget_metric_1_value,
        R.id.widget_metric_2_value,
        R.id.widget_metric_3_value,
        R.id.widget_metric_4_value
    )

    fun layoutRes(kind: WidgetKind, tier: WidgetLayoutTier): Int = when (kind) {
        WidgetKind.QUICK -> when (tier) {
            WidgetLayoutTier.COMPACT -> R.layout.widget_cuelens_quick_compact
            WidgetLayoutTier.WIDE -> R.layout.widget_cuelens_quick
            WidgetLayoutTier.LARGE -> R.layout.widget_cuelens_quick_large
        }
        WidgetKind.PROGRESS -> when (tier) {
            WidgetLayoutTier.COMPACT -> R.layout.widget_cuelens_progress_compact
            WidgetLayoutTier.WIDE -> R.layout.widget_cuelens_progress_wide
            WidgetLayoutTier.LARGE -> R.layout.widget_cuelens_progress_large
        }
        WidgetKind.CHECKLIST -> when (tier) {
            WidgetLayoutTier.COMPACT -> R.layout.widget_cuelens_checklist_compact
            WidgetLayoutTier.WIDE -> R.layout.widget_cuelens_checklist_wide
            WidgetLayoutTier.LARGE -> R.layout.widget_cuelens_checklist_large
        }
        WidgetKind.STORY -> when (tier) {
            WidgetLayoutTier.COMPACT -> R.layout.widget_cuelens_story_compact
            WidgetLayoutTier.WIDE -> R.layout.widget_cuelens_story_wide
            WidgetLayoutTier.LARGE -> R.layout.widget_cuelens_story_large
        }
        WidgetKind.INSIGHTS -> when (tier) {
            WidgetLayoutTier.COMPACT -> R.layout.widget_cuelens_insights_compact
            WidgetLayoutTier.WIDE -> R.layout.widget_cuelens_insights_wide
            WidgetLayoutTier.LARGE -> R.layout.widget_cuelens_insights_large
        }
    }

    /**
     * Android 12+ 响应式 RemoteViews：同一个组件按宿主可用尺寸自动选用最合适的档位布局。
     * 理想尺寸取 [WidgetLayoutPolicy.responsiveSpecs]（2×2 → 110×110dp，4×2 → 250×110dp，4×3 → 250×160dp）。
     */
    @RequiresApi(Build.VERSION_CODES.S)
    fun buildSizedRemoteViews(
        context: Context,
        widgetId: Int,
        kind: WidgetKind,
        snapshot: WidgetHomeSnapshot,
        config: WidgetConfig,
        palette: WidgetPalette
    ): RemoteViews {
        val sized = LinkedHashMap<SizeF, RemoteViews>()
        WidgetLayoutPolicy.responsiveSpecs(kind).forEach { spec ->
            sized[SizeF(spec.widthDp, spec.heightDp)] =
                buildTierRemoteViews(context, widgetId, kind, spec.tier, snapshot, config, palette)
        }
        return RemoteViews(sized)
    }

    /** 单档 RemoteViews（Android 11 及以下按 options 选档，或单测/宿主不支持 sized RemoteViews 时使用）。 */
    fun buildTierRemoteViews(
        context: Context,
        widgetId: Int,
        kind: WidgetKind,
        tier: WidgetLayoutTier,
        snapshot: WidgetHomeSnapshot,
        config: WidgetConfig,
        palette: WidgetPalette
    ): RemoteViews {
        val views = RemoteViews(context.packageName, layoutRes(kind, tier))
        when (kind) {
            WidgetKind.QUICK -> bindQuick(context, views, widgetId, tier, snapshot, palette)
            WidgetKind.PROGRESS -> bindProgress(context, views, widgetId, tier, snapshot, palette)
            WidgetKind.CHECKLIST -> bindChecklist(context, views, widgetId, tier, snapshot, config.checklistFocus, palette)
            WidgetKind.STORY -> bindStory(context, views, widgetId, tier, snapshot, palette)
            WidgetKind.INSIGHTS -> bindInsights(context, views, widgetId, tier, snapshot, palette)
        }
        return views
    }

    // ------------------------------------------------------------------
    // 通用样式
    // ------------------------------------------------------------------

    private fun toneColor(palette: WidgetPalette, tone: WidgetTone): Int = when (tone) {
        WidgetTone.NEUTRAL -> palette.inkSecondary
        WidgetTone.INFO -> palette.accentBlue
        WidgetTone.SUCCESS -> palette.accentEmeraldInk
        WidgetTone.WARNING -> palette.accentAmberInk
        WidgetTone.DANGER -> palette.accentCoralInk
    }

    private fun RemoteViews.applyCardBackground(palette: WidgetPalette) {
        setInt(
            R.id.widget_root,
            "setBackgroundResource",
            if (palette.isDark) R.drawable.widget_card_bg_dark else R.drawable.widget_card_bg
        )
    }

    private fun RemoteViews.styleHeader(palette: WidgetPalette, title: String, badge: String, badgeTone: WidgetTone) {
        setTextViewText(R.id.widget_title, title)
        setTextColor(R.id.widget_title, palette.inkPrimary)
        setTextViewText(R.id.widget_badge, badge)
        setTextColor(R.id.widget_badge, toneColor(palette, badgeTone))
        setInt(
            R.id.widget_badge,
            "setBackgroundResource",
            if (palette.isDark) R.drawable.widget_btn_secondary_dark else R.drawable.widget_btn_secondary
        )
    }

    private fun RemoteViews.stylePanel(panelId: Int, palette: WidgetPalette) {
        setInt(
            panelId,
            "setBackgroundResource",
            if (palette.isDark) R.drawable.widget_panel_bg_dark else R.drawable.widget_panel_bg
        )
    }

    private fun RemoteViews.stylePrimaryButton(buttonId: Int, palette: WidgetPalette) {
        setInt(
            buttonId,
            "setBackgroundResource",
            if (palette.isDark) R.drawable.widget_btn_primary_dark else R.drawable.widget_btn_primary
        )
        setTextColor(buttonId, palette.primaryButtonText)
    }

    private fun RemoteViews.styleSecondaryButton(buttonId: Int, palette: WidgetPalette, accentText: Boolean = false) {
        setInt(
            buttonId,
            "setBackgroundResource",
            if (palette.isDark) R.drawable.widget_btn_secondary_dark else R.drawable.widget_btn_secondary
        )
        setTextColor(buttonId, if (accentText) palette.accentBlue else palette.secondaryButtonText)
    }

    private fun RemoteViews.bindClick(
        context: Context,
        widgetId: Int,
        kind: WidgetKind,
        viewId: Int,
        action: WidgetAction
    ) {
        setOnClickPendingIntent(viewId, WidgetPendingIntents.create(context, widgetId, action, kind))
    }

    private fun RemoteViews.bindMetrics(
        metrics: List<WidgetMetric>,
        palette: WidgetPalette,
        count: Int
    ) {
        val safeCount = minOf(count, metrics.size, metricCaptionIds.size)
        for (i in 0 until safeCount) {
            val metric = metrics[i]
            setTextViewText(metricCaptionIds[i], metric.caption)
            setTextColor(metricCaptionIds[i], palette.inkSecondary)
            setTextViewText(metricValueIds[i], metric.value)
            setTextColor(metricValueIds[i], toneColor(palette, metric.tone))
        }
    }

    private fun RemoteViews.bindRing(percent: Int, percentLabel: String, palette: WidgetPalette) {
        setImageViewBitmap(R.id.widget_ring, WidgetArtRenderer.renderProgressRing(percent, palette))
        setTextViewText(R.id.widget_percent, percentLabel)
        setTextColor(R.id.widget_percent, palette.inkPrimary)
    }

    // ------------------------------------------------------------------
    // 1. 随拍工作台
    // ------------------------------------------------------------------

    private fun bindQuick(
        context: Context,
        views: RemoteViews,
        widgetId: Int,
        tier: WidgetLayoutTier,
        home: WidgetHomeSnapshot,
        palette: WidgetPalette
    ) {
        val content = WidgetContentBuilder.quick(home)
        views.applyCardBackground(palette)
        views.styleHeader(palette, content.title, content.badge, content.badgeTone)
        views.setTextViewText(R.id.widget_subtitle, content.subtitle)
        views.setTextColor(R.id.widget_subtitle, palette.inkSecondary)

        views.stylePrimaryButton(R.id.widget_btn_pro_cam, palette)
        views.styleSecondaryButton(R.id.widget_btn_edit, palette)
        views.styleSecondaryButton(R.id.widget_btn_album, palette, accentText = true)
        views.bindClick(context, widgetId, WidgetKind.QUICK, R.id.widget_btn_pro_cam, WidgetAction(WidgetDestination.CAMERA_PRO))
        views.bindClick(context, widgetId, WidgetKind.QUICK, R.id.widget_btn_edit, WidgetAction(WidgetDestination.EDIT))
        views.bindClick(context, widgetId, WidgetKind.QUICK, R.id.widget_btn_album, WidgetAction(WidgetDestination.ALBUM))
        views.bindClick(context, widgetId, WidgetKind.QUICK, R.id.widget_root, WidgetAction(WidgetDestination.PROJECTS))

        if (tier == WidgetLayoutTier.LARGE) {
            views.stylePanel(R.id.widget_metrics_panel, palette)
            views.bindMetrics(content.metrics, palette, count = 3)
            views.setTextViewText(R.id.widget_tip, content.tip)
            views.setTextColor(R.id.widget_tip, palette.accentBlue)
        }
    }

    // ------------------------------------------------------------------
    // 2. 项目进度
    // ------------------------------------------------------------------

    private fun bindProgress(
        context: Context,
        views: RemoteViews,
        widgetId: Int,
        tier: WidgetLayoutTier,
        home: WidgetHomeSnapshot,
        palette: WidgetPalette
    ) {
        val content = WidgetContentBuilder.progress(home)
        views.applyCardBackground(palette)
        views.styleHeader(palette, content.title, content.badge, content.badgeTone)
        views.bindRing(content.percent, content.percentLabel, palette)
        views.setTextViewText(R.id.widget_next_slot, content.nextLine)
        views.setTextColor(R.id.widget_next_slot, palette.accentBlue)
        views.setTextViewText(R.id.widget_summary, content.summary)
        views.setTextColor(R.id.widget_summary, palette.inkSecondary)

        views.stylePrimaryButton(R.id.widget_btn_primary, palette)
        views.styleSecondaryButton(R.id.widget_btn_secondary, palette, accentText = true)
        views.setTextViewText(R.id.widget_btn_primary, content.primaryLabel)
        views.setTextViewText(R.id.widget_btn_secondary, content.secondaryLabel)
        views.bindClick(context, widgetId, WidgetKind.PROGRESS, R.id.widget_btn_primary, content.primaryAction)
        views.bindClick(context, widgetId, WidgetKind.PROGRESS, R.id.widget_btn_secondary, content.secondaryAction)
        views.bindClick(context, widgetId, WidgetKind.PROGRESS, R.id.widget_root, content.primaryAction)
        views.bindClick(context, widgetId, WidgetKind.PROGRESS, R.id.widget_ring, content.primaryAction)

        if (tier == WidgetLayoutTier.LARGE) {
            views.stylePanel(R.id.widget_gap_panel, palette)
            val gapIds = intArrayOf(R.id.widget_gap_1, R.id.widget_gap_2)
            val lines: List<String> = when {
                home.gaps.isEmpty() -> listOf(content.gapLines.firstOrNull() ?: "暂无待补拍项")
                else -> content.gapLines.take(2)
            }
            gapIds.forEachIndexed { index, id ->
                val line = lines.getOrNull(index)
                if (line == null) {
                    views.setViewVisibility(id, View.GONE)
                } else {
                    views.setViewVisibility(id, View.VISIBLE)
                    views.setTextViewText(id, line)
                    views.setTextColor(id, if (index == 0) palette.inkPrimary else palette.inkSecondary)
                }
            }
            views.bindClick(context, widgetId, WidgetKind.PROGRESS, R.id.widget_gap_panel, content.secondaryAction)
        }
    }

    // ------------------------------------------------------------------
    // 3. 待补拍与事实
    // ------------------------------------------------------------------

    private fun bindChecklist(
        context: Context,
        views: RemoteViews,
        widgetId: Int,
        tier: WidgetLayoutTier,
        home: WidgetHomeSnapshot,
        focus: WidgetChecklistFocus,
        palette: WidgetPalette
    ) {
        val content = WidgetContentBuilder.checklist(home, focus)
        views.applyCardBackground(palette)
        views.styleHeader(
            palette,
            if (tier == WidgetLayoutTier.COMPACT) content.compactTitle else content.title,
            if (tier == WidgetLayoutTier.COMPACT) content.compactBadge else content.badge,
            content.badgeTone
        )

        if (tier == WidgetLayoutTier.LARGE) {
            views.stylePanel(R.id.widget_gap_panel, palette)
            views.stylePanel(R.id.widget_facts_panel, palette)
            views.setViewVisibility(R.id.widget_gap_panel, if (content.showGaps) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_facts_panel, if (content.showFacts) View.VISIBLE else View.GONE)

            views.setTextColor(R.id.widget_gap_caption, palette.inkSecondary)
            views.setTextColor(R.id.widget_facts_caption, palette.inkSecondary)
            views.setTextViewText(R.id.widget_gap_count, content.gapCountLabel)
            views.setTextColor(
                R.id.widget_gap_count,
                when {
                    content.gapCount > 0 -> palette.accentAmberInk
                    content.gapCountLabel == "—" -> palette.inkMuted
                    else -> palette.accentEmeraldInk
                }
            )
            views.setTextViewText(R.id.widget_gap_line, content.gapBreakdownLine)
            views.setTextColor(R.id.widget_gap_line, palette.inkPrimary)
            views.setTextViewText(R.id.widget_top_gap, content.topGapShortLine)
            views.setTextColor(R.id.widget_top_gap, palette.accentBlue)

            views.setTextViewText(R.id.widget_facts_count, content.factsCountLabel)
            views.setTextColor(
                R.id.widget_facts_count,
                when {
                    home.factsPendingConflict > 0 || home.factsNeedsReview > 0 -> palette.accentAmberInk
                    home.factsTotal > 0 -> palette.accentEmeraldInk
                    else -> palette.inkMuted
                }
            )
            views.setTextViewText(R.id.widget_facts_line, content.factsBreakdownLine)
            views.setTextColor(R.id.widget_facts_line, palette.inkPrimary)
            views.setTextViewText(R.id.widget_conflict_line, content.conflictShortLine)
            views.setTextColor(
                R.id.widget_conflict_line,
                if (home.factsPendingConflict > 0) palette.accentAmberInk else palette.accentBlue
            )
        } else {
            if (tier == WidgetLayoutTier.WIDE) {
                views.stylePanel(R.id.widget_gap_panel, palette)
            }
            val (firstLine, secondLine) = when {
                focus == WidgetChecklistFocus.GAPS_ONLY -> content.gapLine to content.topGapLine
                focus == WidgetChecklistFocus.FACTS_ONLY -> content.factsLine to content.conflictLine
                else -> content.gapLine to content.factsLine
            }
            views.setTextViewText(R.id.widget_gap_line, firstLine)
            views.setTextColor(R.id.widget_gap_line, palette.inkPrimary)
            views.setTextViewText(R.id.widget_facts_line, secondLine)
            views.setTextColor(R.id.widget_facts_line, palette.inkSecondary)
        }

        views.stylePrimaryButton(R.id.widget_btn_primary, palette)
        views.styleSecondaryButton(R.id.widget_btn_secondary, palette, accentText = true)
        views.setTextViewText(R.id.widget_btn_primary, content.primaryLabel)
        views.setTextViewText(R.id.widget_btn_secondary, content.secondaryLabel)
        views.bindClick(context, widgetId, WidgetKind.CHECKLIST, R.id.widget_btn_primary, content.primaryAction)
        views.bindClick(context, widgetId, WidgetKind.CHECKLIST, R.id.widget_btn_secondary, content.secondaryAction)
        views.bindClick(context, widgetId, WidgetKind.CHECKLIST, R.id.widget_root, content.primaryAction)
    }

    // ------------------------------------------------------------------
    // 4. 章节金句
    // ------------------------------------------------------------------

    private fun bindStory(
        context: Context,
        views: RemoteViews,
        widgetId: Int,
        tier: WidgetLayoutTier,
        home: WidgetHomeSnapshot,
        palette: WidgetPalette
    ) {
        val content = WidgetContentBuilder.story(home)
        views.applyCardBackground(palette)
        views.styleHeader(palette, content.title, content.badge, content.badgeTone)

        if (tier != WidgetLayoutTier.COMPACT) {
            if (tier == WidgetLayoutTier.LARGE) {
                views.stylePanel(R.id.widget_quote_panel, palette)
                views.stylePanel(R.id.widget_chapter_panel, palette)
            }
            views.setInt(R.id.widget_quote_bar, "setBackgroundColor", palette.accentBlue)
            views.setTextViewText(R.id.widget_quote, content.quote)
            views.setTextColor(R.id.widget_quote, palette.inkPrimary)
            views.setTextViewText(R.id.widget_quote_source, content.quoteSource)
            views.setTextColor(R.id.widget_quote_source, palette.inkSecondary)
            views.setTextViewText(R.id.widget_chapter_headline, content.chapterHeadline)
            views.setTextColor(R.id.widget_chapter_headline, palette.inkPrimary)
            views.setTextViewText(R.id.widget_chapter_meta, content.chapterMeta)
            views.setTextColor(R.id.widget_chapter_meta, palette.inkSecondary)
        } else {
            views.setTextViewText(R.id.widget_quote, content.quote)
            views.setTextColor(R.id.widget_quote, palette.inkPrimary)
            views.setTextViewText(R.id.widget_quote_source, content.quoteSource)
            views.setTextColor(R.id.widget_quote_source, palette.inkSecondary)
            views.setInt(R.id.widget_quote_bar, "setBackgroundColor", palette.accentBlue)
        }

        if (tier == WidgetLayoutTier.COMPACT) {
            views.setTextViewText(
                R.id.widget_footer_hint,
                if (home.hasProject) "${content.primaryLabel} ›" else "打开项目 ›"
            )
            views.setTextColor(R.id.widget_footer_hint, palette.accentBlue)
        } else {
            views.stylePrimaryButton(R.id.widget_btn_primary, palette)
            views.styleSecondaryButton(R.id.widget_btn_secondary, palette, accentText = true)
            views.setTextViewText(R.id.widget_btn_primary, content.primaryLabel)
            views.setTextViewText(R.id.widget_btn_secondary, content.secondaryLabel)
            views.bindClick(context, widgetId, WidgetKind.STORY, R.id.widget_btn_primary, content.primaryAction)
            views.bindClick(context, widgetId, WidgetKind.STORY, R.id.widget_btn_secondary, content.secondaryAction)
        }

        if (tier == WidgetLayoutTier.LARGE) {
            val extraLines = listOf(
                content.chapterLines.getOrNull(1),
                content.chapterLines.getOrNull(2)
            )
            val lineIds = intArrayOf(R.id.widget_chapter_1, R.id.widget_chapter_2)
            lineIds.forEachIndexed { index, id ->
                val line = extraLines[index]
                if (line == null) {
                    views.setViewVisibility(id, View.GONE)
                } else {
                    views.setViewVisibility(id, View.VISIBLE)
                    views.setTextViewText(id, line)
                    views.setTextColor(id, palette.inkSecondary)
                }
            }
            val footer = when {
                home.chaptersStale -> content.sourceLine
                home.recentExportFileName != null -> "${content.recentExportMeta} · ${content.recentExportLine}"
                else -> content.sourceLine
            }
            views.setTextViewText(R.id.widget_footer_info, footer)
            views.setTextColor(
                R.id.widget_footer_info,
                if (home.chaptersStale) palette.accentAmberInk else palette.inkSecondary
            )
        }
        views.bindClick(context, widgetId, WidgetKind.STORY, R.id.widget_root, content.primaryAction)
    }

    // ------------------------------------------------------------------
    // 5. 遥测评测
    // ------------------------------------------------------------------

    private fun bindInsights(
        context: Context,
        views: RemoteViews,
        widgetId: Int,
        tier: WidgetLayoutTier,
        home: WidgetHomeSnapshot,
        palette: WidgetPalette
    ) {
        val content = WidgetContentBuilder.insights(home)
        views.applyCardBackground(palette)
        views.styleHeader(palette, content.title, content.badge, content.badgeTone)

        when (tier) {
            WidgetLayoutTier.COMPACT -> {
                views.bindMetrics(content.metrics, palette, count = 2)
                views.setTextViewText(R.id.widget_footer_hint, "点击查看遥测与评测 ›")
                views.setTextColor(R.id.widget_footer_hint, palette.accentBlue)
            }
            WidgetLayoutTier.WIDE, WidgetLayoutTier.LARGE -> {
                views.stylePanel(R.id.widget_metrics_panel, palette)
                views.bindMetrics(content.metrics, palette, count = 4)
                views.stylePrimaryButton(R.id.widget_btn_primary, palette)
                views.styleSecondaryButton(R.id.widget_btn_secondary, palette, accentText = true)
                views.setTextViewText(R.id.widget_btn_primary, content.primaryLabel)
                views.setTextViewText(R.id.widget_btn_secondary, content.secondaryLabel)
                views.bindClick(context, widgetId, WidgetKind.INSIGHTS, R.id.widget_btn_primary, content.primaryAction)
                views.bindClick(context, widgetId, WidgetKind.INSIGHTS, R.id.widget_btn_secondary, content.secondaryAction)
                if (tier == WidgetLayoutTier.LARGE) {
                    views.setTextViewText(R.id.widget_footnote, content.footnote)
                    views.setTextColor(R.id.widget_footnote, palette.inkSecondary)
                }
            }
        }
        views.bindClick(context, widgetId, WidgetKind.INSIGHTS, R.id.widget_root, content.primaryAction)
    }
}

/** 小组件 PendingIntent：显式 Intent + Deep Link data + 旧版 extra，requestCode 按实例与目的地隔离。 */
internal object WidgetPendingIntents {
    fun create(context: Context, widgetId: Int, action: WidgetAction, source: WidgetKind): PendingIntent {
        val normalized = action.normalized()
        val destination = normalized.destination
        val uri = WidgetDeepLinkSpec.buildUri(normalized, source)
        val intent = Intent(context, MainActivity::class.java).apply {
            this.action = Intent.ACTION_VIEW
            data = Uri.parse(uri)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(WidgetDeepLinkSpec.EXTRA_DEEP_LINK_TARGET, destination.key)
            WidgetDeepLinkSpec.legacyTabName(destination)?.let { putExtra(WidgetDeepLinkSpec.EXTRA_LAUNCH_TAB, it) }
            putExtra(WidgetDeepLinkSpec.EXTRA_OPEN_PRO_CAMERA, WidgetDeepLinkSpec.legacyOpenProCamera(destination))
            destination.panel?.let { putExtra(WidgetDeepLinkSpec.EXTRA_WIDGET_PANEL, it.key) }
            normalized.slotId?.let { putExtra(WidgetDeepLinkSpec.EXTRA_SHOOT_SLOT_ID, it) }
            putExtra(WidgetDeepLinkSpec.EXTRA_WIDGET_SOURCE, source.key)
        }
        val requestCode = WidgetDeepLinkSpec.pendingIntentRequestCode(widgetId, destination)
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

/** Canvas 生成的进度环位图（不新增图片/联网依赖，颜色跟随当前小组件调色板）。 */
internal object WidgetArtRenderer {
    fun renderProgressRing(percent: Int, palette: WidgetPalette, sizePx: Int = 144): Bitmap {
        val size = sizePx.coerceIn(48, 384)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = size * 0.13f
        val inset = stroke / 2f + 1f
        val rect = RectF(inset, inset, size - inset, size - inset)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
        }
        paint.color = palette.divider
        canvas.drawArc(rect, 0f, 360f, false, paint)

        val clamped = percent.coerceIn(0, 100)
        if (clamped > 0) {
            paint.color = palette.progressColor(clamped)
            canvas.drawArc(rect, -90f, 360f * clamped / 100f, false, paint)
        }
        return bitmap
    }
}
