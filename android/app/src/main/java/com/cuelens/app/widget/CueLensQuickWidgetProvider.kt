package com.cuelens.app.widget

/**
 * 「随拍工作台」小组件（原有 4×2 组件的扩展版）：
 * - 保留既有 ComponentName / 布局资源 / 旧版 extra 常量，已放置到桌面的组件升级后继续可用；
 * - 由 [CueLensWidgetProviderBase] 统一处理 2×2 / 4×2 / 4×3 响应式布局、深浅色、配置与省电刷新；
 * - 点击跳转改为显式 Deep Link + 旧版 extra 双写，兼容旧入口。
 */
class CueLensQuickWidgetProvider : CueLensWidgetProviderBase(WidgetKind.QUICK) {
    companion object {
        const val EXTRA_LAUNCH_TAB = WidgetDeepLinkSpec.EXTRA_LAUNCH_TAB
        const val EXTRA_OPEN_PRO_CAMERA = WidgetDeepLinkSpec.EXTRA_OPEN_PRO_CAMERA
    }
}
