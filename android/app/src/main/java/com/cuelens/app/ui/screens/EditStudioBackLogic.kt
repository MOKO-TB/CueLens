package com.cuelens.app.ui.screens

/** 剪辑台内部可被返回键逐层关闭的面板（按优先级从高到低）。 */
enum class EditPanelLayer {
    REDACTION_TEMPLATE,
    REDACTION_EDIT,
    NLE_INSPECTOR,
    TRIM_CARD
}

data class EditPanelFlags(
    val redactionTemplate: Boolean = false,
    val redactionEdit: Boolean = false,
    val nleInspector: Boolean = false,
    val trimCard: Boolean = false
)

/**
 * 剪辑台返回键与导航收起纯逻辑（任务卡 03，纯 Kotlin，可 JVM 单测）。
 *
 * - 返回键先关当前面板：模板待放置 → 手动脱敏编辑 → 时间线微调面板 → 展开的裁剪卡片；
 *   全部关闭后，返回键才离开精剪（回到项目页），与顶部「返回项目」一致；
 * - 手机进入精剪默认收起全局底部导航（可一键展开 / 收起），平板同等收起左侧导航栏；
 *   收起时由剪辑台顶栏常显「项目 / 相册 / 展开导航」入口，保证返回项目与转相册路径清晰。
 */
object EditStudioBackLogic {

    fun nextPanel(flags: EditPanelFlags): EditPanelLayer? = when {
        flags.redactionTemplate -> EditPanelLayer.REDACTION_TEMPLATE
        flags.redactionEdit -> EditPanelLayer.REDACTION_EDIT
        flags.nleInspector -> EditPanelLayer.NLE_INSPECTOR
        flags.trimCard -> EditPanelLayer.TRIM_CARD
        else -> null
    }

    /** 系统返回键：有面板先关面板；无面板时从精剪返回项目页（不直接退出应用）。 */
    fun systemBack(flags: EditPanelFlags): SystemBackAction =
        nextPanel(flags)?.let { SystemBackAction.ClosePanel(it) } ?: SystemBackAction.LeaveEditToProjects

    sealed class SystemBackAction {
        data class ClosePanel(val layer: EditPanelLayer) : SystemBackAction()
        object LeaveEditToProjects : SystemBackAction()
    }

    /** 是否收起手机底部全局导航。 */
    fun hidePhoneBottomNav(isEditTab: Boolean, focusNavCollapsed: Boolean): Boolean =
        isEditTab && focusNavCollapsed

    /** 是否收起平板左侧全局导航栏。 */
    fun hideTabletRail(isEditTab: Boolean, focusNavCollapsed: Boolean): Boolean =
        isEditTab && focusNavCollapsed

    /** 收起全局导航时，顶部入口按钮文案。 */
    fun navToggleLabel(focusNavCollapsed: Boolean): String = if (focusNavCollapsed) "展开导航" else "收起导航"
}
