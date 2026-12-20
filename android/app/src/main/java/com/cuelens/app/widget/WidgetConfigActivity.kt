package com.cuelens.app.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cuelens.app.model.ThemeMode
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueLensTheme
import com.cuelens.app.ui.theme.CueTypography

/**
 * 桌面小组件配置页（Android 标准 `AppWidgetProviderInfo.configure` 指向的 Activity）。
 *
 * 每个小组件实例可独立设置：外观（跟随应用 / 浅色 / 深色）、刷新策略（智能 / 跟随系统周期）、
 * 「待补拍与事实」组件的内容侧重（补拍 + 事实 / 仅待补拍 / 仅事实核对）。
 * 配置保存在既有 `cuelens_widget_state` 偏好文件内，随「全部本地数据清除」一并清空。
 */
class WidgetConfigActivity : ComponentActivity() {

    private var widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        widgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val kind = resolveKind(widgetId)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID || kind == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        // 用户按返回键取消添加时，宿主据此丢弃该实例。
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))

        val initialConfig = CueLensWidgetUpdater.loadConfig(this, widgetId)
        val home = CueLensWidgetUpdater.loadHomeSnapshot(this)
        val appThemeMode = runCatching { ThemeMode.valueOf(home.appThemeMode) }.getOrDefault(ThemeMode.SYSTEM)
        val systemNight = CueLensWidgetUpdater.isSystemNight(this)

        setContent {
            WidgetConfigScreen(
                kind = kind,
                initialConfig = initialConfig,
                appThemeMode = appThemeMode,
                systemNight = systemNight,
                onDarkThemeChanged = { dark -> applySystemBarStyle(dark) },
                onCancel = { finish() },
                onConfirm = { config -> applyAndFinish(kind, config) }
            )
        }
    }

    /** 预览切换深浅色时同步状态栏 / 导航栏图标明暗，避免深色预览下状态栏图标不可见。 */
    private fun applySystemBarStyle(dark: Boolean) {
        enableEdgeToEdge(
            statusBarStyle = if (dark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            },
            navigationBarStyle = if (dark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            }
        )
    }

    private fun resolveKind(id: Int): WidgetKind? {
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return null
        val info = runCatching { AppWidgetManager.getInstance(this).getAppWidgetInfo(id) }.getOrNull()
        val className = info?.provider?.className
        return WidgetKind.fromProviderClassName(className)
            ?: WidgetKind.fromProviderClassName(intent?.getStringExtra(EXTRA_PROVIDER_CLASS))
    }

    private fun applyAndFinish(kind: WidgetKind, config: WidgetConfig) {
        CueLensWidgetUpdater.saveConfig(this, widgetId, config)
        // 保存后强制重绘该实例（新添加的实例此前尚未渲染过，也保证编辑已有实例后立即生效）。
        CueLensWidgetUpdater.updateWidget(this, widgetId, kind, force = true)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        setResult(RESULT_OK, result)
        finish()
    }

    companion object {
        /** 仅供测试宿主 / 调试显式传入 provider 类名，标准桌面不会发送该 extra。 */
        const val EXTRA_PROVIDER_CLASS = "com.cuelens.app.extra.WIDGET_PROVIDER_CLASS"
    }
}

@Composable
private fun WidgetConfigScreen(
    kind: WidgetKind,
    initialConfig: WidgetConfig,
    appThemeMode: ThemeMode,
    systemNight: Boolean,
    onDarkThemeChanged: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onConfirm: (WidgetConfig) -> Unit
) {
    var appearance by remember { mutableStateOf(initialConfig.appearance) }
    var refreshMode by remember { mutableStateOf(initialConfig.refreshMode) }
    var checklistFocus by remember { mutableStateOf(initialConfig.checklistFocus) }

    val previewThemeMode = when (appearance) {
        WidgetAppearance.LIGHT -> ThemeMode.LIGHT
        WidgetAppearance.DARK -> ThemeMode.DARK
        WidgetAppearance.FOLLOW_APP -> appThemeMode
    }
    val effectiveDark = WidgetThemeResolver.isDark(appearance, appThemeMode.name, systemNight)
    LaunchedEffect(effectiveDark) { onDarkThemeChanged(effectiveDark) }

    CueLensTheme(themeMode = previewThemeMode) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(CueColors.BgCanvas)
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "配置「${kind.displayName}」小组件",
                fontSize = CueTypography.pageTitleSize,
                lineHeight = CueTypography.pageTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary
            )
            Text(
                text = kind.pickerDescription,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )

            StudioCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = CueDimens.radiusLg,
                containerColor = CueColors.CardSurface,
                contentPadding = 12.dp
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "外观",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = CueTypography.emphasisWeight,
                        color = CueColors.InkSecondary
                    )
                    CueChoiceChips(
                        options = WidgetAppearance.entries,
                        selected = appearance,
                        onSelect = { appearance = it },
                        label = { it.label },
                        columns = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = appearance.hint,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                    Text(
                        text = "当前预览生效：${if (effectiveDark) "深色" else "浅色"}（点击下方「完成」后立即应用到桌面组件）",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.AccentBlue
                    )
                }
            }

            if (kind.supportsChecklistFocus) {
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.CardSurface,
                    contentPadding = 12.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "内容侧重",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkSecondary
                        )
                        CueChoiceChips(
                            options = WidgetChecklistFocus.entries,
                            selected = checklistFocus,
                            onSelect = { checklistFocus = it },
                            label = { it.label },
                            columns = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = checklistFocus.hint,
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                }
            }

            StudioCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = CueDimens.radiusLg,
                containerColor = CueColors.CardSurface,
                contentPadding = 12.dp
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "刷新与省电策略",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = CueTypography.emphasisWeight,
                        color = CueColors.InkSecondary
                    )
                    CueChoiceChips(
                        options = WidgetRefreshMode.entries,
                        selected = refreshMode,
                        onSelect = { refreshMode = it },
                        label = { it.label },
                        columns = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = refreshMode.hint,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                    Text(
                        text = "系统周期刷新由桌面调度（AppWidget 最短约 30 分钟，ColorOS 等系统可能进一步合并或延迟）；" +
                            "每次在 CueLens 内拍摄、补拍、校验事实、生成章节、导出或清除数据后，组件会立即同步。",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }
            }

            StudioCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = CueDimens.radiusLg,
                containerColor = CueColors.SurfaceSubtle,
                contentPadding = 12.dp
            ) {
                Text(
                    text = "尺寸与 OPPO ColorOS 说明：支持 2×2、4×2、4×3 及更大尺寸自适应；在 ColorOS 桌面长按组件可拖动调整大小，或长按选择编辑重新打开本页。" +
                        "本组件基于 Android 标准 AppWidget 实现，未接入 OPPO 泛在小组件 / 速览卡片（CardWidget）等专有 SDK；" +
                        "在 ColorOS 上会按系统桌面的圆角裁切、栅格与刷新策略显示，添加路径为「桌面双指捏合 / 长按空白 → 插件或卡片 → CueLens 随拍场记」。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }

            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CueSecondaryButton(
                    text = "取消",
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                )
                CuePrimaryButton(
                    text = "完成",
                    onClick = {
                        onConfirm(
                            WidgetConfig(
                                appearance = appearance,
                                refreshMode = refreshMode,
                                checklistFocus = checklistFocus
                            )
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
