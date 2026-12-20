package com.cuelens.app.widget

/** 小组件点击后需要主界面打开的弹层（由 MainActivity / CueLensRoot 消费）。 */
enum class WidgetPanel(val key: String) {
    GAP_REPORT("gap_report"),
    TELEMETRY("telemetry"),
    FEEDBACK("feedback"),
    CREATION_RECEIPT("creation_receipt");

    companion object {
        fun fromKeySafe(raw: String?): WidgetPanel? = entries.firstOrNull { it.key == raw }
    }
}

/**
 * 小组件跳转目的地：
 * - 页面类：切换 CueTab 并附带参数；
 * - 弹层类：打开既有缺口报告 / 遥测仪表盘 / 评测面板（沿用同意门禁）/ 成片回执。
 */
enum class WidgetDestination(
    val key: String,
    val tabName: String?,
    val openProCamera: Boolean = false,
    val panel: WidgetPanel? = null
) {
    CAMERA_PRO("camera_pro", "CAMERA", openProCamera = true),
    CAMERA("camera", "CAMERA"),
    CAMERA_SLOT("camera_slot", "CAMERA"),
    EDIT("edit", "EDIT"),
    ALBUM("album", "ALBUM"),
    PROJECTS("projects", "PROJECTS"),
    GAP_REPORT("gap_report", null, panel = WidgetPanel.GAP_REPORT),
    TELEMETRY("telemetry", null, panel = WidgetPanel.TELEMETRY),
    FEEDBACK("feedback", null, panel = WidgetPanel.FEEDBACK),
    CREATION_RECEIPT("creation_receipt", "EDIT", panel = WidgetPanel.CREATION_RECEIPT);

    companion object {
        fun fromKeySafe(raw: String?): WidgetDestination? = entries.firstOrNull { it.key == raw }
    }
}

/** 一次按钮 / 卡片点击对应的语义动作。CAMERA_SLOT 必须携带有效槽位 id，否则归一化为普通 CAMERA。 */
data class WidgetAction(
    val destination: WidgetDestination,
    val slotId: Long? = null
) {
    fun normalized(): WidgetAction {
        val validSlot = slotId != null && slotId > 0L
        return when (destination) {
            WidgetDestination.CAMERA_SLOT -> if (validSlot) this else WidgetAction(WidgetDestination.CAMERA)
            else -> WidgetAction(destination)
        }
    }

    val key: String
        get() {
            val n = normalized()
            return if (n.destination == WidgetDestination.CAMERA_SLOT) "${n.destination.key}:${n.slotId}" else n.destination.key
        }

    companion object {
        fun camera(slotId: Long?): WidgetAction =
            if (slotId != null && slotId > 0L) WidgetAction(WidgetDestination.CAMERA_SLOT, slotId)
            else WidgetAction(WidgetDestination.CAMERA)
    }
}

/** 解析后的小组件启动请求（纯数据，不含 Intent）。 */
data class WidgetLaunchRequest(
    val destination: WidgetDestination,
    val slotId: Long? = null,
    val sourceKey: String? = null
) {
    val action: WidgetAction get() = WidgetAction(destination, slotId).normalized()
    val slotIdOrNull: Long? get() = slotId?.takeIf { it > 0L }
}

/**
 * 小组件 Deep Link 规范（纯 Kotlin）：
 * `cuelens://widget/open?target=<destination>[&slot=<slotId>][&src=<widgetKind>]`
 *
 * 同时兼容旧版显式 extra（extra_launch_tab / extra_open_pro_camera），不破坏既有 4×2 快捷组件的跳转。
 */
object WidgetDeepLinkSpec {
    const val SCHEME = "cuelens"
    const val HOST = "widget"
    const val PATH = "open"
    const val URI_PREFIX = "$SCHEME://$HOST/$PATH"

    const val EXTRA_LAUNCH_TAB = "extra_launch_tab"
    const val EXTRA_OPEN_PRO_CAMERA = "extra_open_pro_camera"
    const val EXTRA_SHOOT_SLOT_ID = "extra_widget_shoot_slot_id"
    const val EXTRA_WIDGET_PANEL = "extra_widget_panel"
    const val EXTRA_WIDGET_SOURCE = "extra_widget_source"
    const val EXTRA_DEEP_LINK_TARGET = "extra_widget_target"

    fun buildUri(action: WidgetAction, source: WidgetKind? = null): String {
        val normalized = action.normalized()
        val parts = mutableListOf("target=${normalized.destination.key}")
        if (normalized.destination == WidgetDestination.CAMERA_SLOT) {
            parts += "slot=${normalized.slotId}"
        }
        if (source != null) parts += "src=${source.key}"
        return "$URI_PREFIX?${parts.joinToString("&")}"
    }

    fun parse(uri: String?): WidgetLaunchRequest? {
        val raw = uri?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val prefix = "$URI_PREFIX?"
        if (!raw.startsWith(prefix, ignoreCase = true)) return null
        val query = raw.substring(prefix.length)
        val params = LinkedHashMap<String, String>()
        query.split('&').forEach { part ->
            if (part.isEmpty()) return@forEach
            val idx = part.indexOf('=')
            if (idx <= 0) return@forEach
            val key = part.substring(0, idx).lowercase()
            val value = part.substring(idx + 1)
            if (key.isNotEmpty()) params[key] = value
        }
        val destination = WidgetDestination.fromKeySafe(params["target"]?.lowercase()) ?: return null
        val slot = params["slot"]?.toLongOrNull()?.takeIf { it > 0L }
        val source = params["src"]?.trim()?.takeIf { it.isNotEmpty() && it.length <= 24 && it.all { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' } }
        return normalize(destination, slot, source)
    }

    /** 兼容旧版 quick provider 的显式 extra。 */
    fun fromLegacyExtras(tabRaw: String?, openProCamera: Boolean): WidgetLaunchRequest? {
        val tab = tabRaw?.trim()?.uppercase().orEmpty()
        val destination = when (tab) {
            "CAMERA" -> if (openProCamera) WidgetDestination.CAMERA_PRO else WidgetDestination.CAMERA
            "EDIT" -> WidgetDestination.EDIT
            "ALBUM" -> WidgetDestination.ALBUM
            "PROJECTS" -> WidgetDestination.PROJECTS
            else -> return null
        }
        return WidgetLaunchRequest(destination = destination)
    }

    /**
     * 优先解析 Intent.data 中的 Deep Link；没有时回退旧版 extra。供 MainActivity 与单测共用。
     */
    fun resolve(
        dataUri: String?,
        legacyTab: String?,
        legacyOpenProCamera: Boolean,
        extraTarget: String? = null,
        extraSlotId: Long? = null,
        extraPanel: String? = null,
        extraSource: String? = null
    ): WidgetLaunchRequest? {
        parse(dataUri)?.let { return it }
        fromLegacyExtras(legacyTab, legacyOpenProCamera)?.let { return it }
        val destination = WidgetDestination.fromKeySafe(extraTarget) ?: extraPanel?.let { panelKey ->
            WidgetDestination.entries.firstOrNull { it.panel?.key == panelKey }
        } ?: return null
        return normalize(destination, extraSlotId, extraSource)
    }

    private fun normalize(destination: WidgetDestination, slotId: Long?, sourceKey: String?): WidgetLaunchRequest {
        return if (destination == WidgetDestination.CAMERA_SLOT && slotId == null) {
            WidgetLaunchRequest(destination = WidgetDestination.CAMERA, sourceKey = sourceKey)
        } else {
            WidgetLaunchRequest(
                destination = destination,
                slotId = if (destination == WidgetDestination.CAMERA_SLOT) slotId else null,
                sourceKey = sourceKey
            )
        }
    }

    /** 唯一 PendingIntent requestCode：同一小组件实例的不同目的地互不覆盖。 */
    fun pendingIntentRequestCode(widgetId: Int, destination: WidgetDestination): Int {
        val raw = (widgetId.toLong() * 131L + destination.ordinal.toLong() * 17L + 1009L) and 0x7fffffffL
        return raw.toInt()
    }

    /** 兼容旧版 extra 的 tab 名称（仅页面类目的地有值）。 */
    fun legacyTabName(destination: WidgetDestination): String? = destination.tabName

    fun legacyOpenProCamera(destination: WidgetDestination): Boolean = destination.openProCamera
}
