package com.cuelens.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 最终 QA 轮发现的界面文案 / 布局口径回归（纯 JVM 源码守卫，不依赖 Android 运行时）：
 * 1) 剪辑台脱敏汇总统计的是整条时间线，文案必须是「全片脱敏框」而非「本片脱敏框」；
 * 2) 体验反馈对照表单的三列窄输入框使用紧凑单行标签，避免「素材\n数」式折行；
 * 3) 对照评测汇总表补充列头（CueLens / 基线），不让读者靠颜色猜列含义；
 * 4) 剪辑台手机顶栏按宽度断点拆成两行，避免标题被压成「演示数据…」与副标题逐字折行；
 * 5) 遥测面板在无记录时显示「—」，不再出现伪造的 99.9% / 0ms / 纯离线；
 * 6) 多画幅批量导出的勾选状态与计数必须由 SnapshotStateList 的当前内容派生（不得用 remember(实例) 缓存）。
 */
class UiCopyRegressionTest {

    private fun source(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/cuelens/app/$relative"),
            File("app/src/main/java/com/cuelens/app/$relative"),
            File("android/app/src/main/java/com/cuelens/app/$relative")
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: generateSequence(File("").absoluteFile) { it.parentFile }
                .map { File(it, "app/src/main/java/com/cuelens/app/$relative") }
                .firstOrNull { it.isFile }
            ?: error("找不到源码文件：$relative")
        return file.readText(Charsets.UTF_8)
    }

    @Test
    fun `redaction summary label counts whole timeline instead of current clip`() {
        val src = source("ui/screens/EditStudioScreen.kt")
        assertTrue(src.contains("append(\"全片脱敏框 \$totalRegions 个\")"))
        assertFalse(src.contains("本片脱敏框"))
    }

    @Test
    fun `feedback comparison form uses compact labels and summary has explicit column headers`() {
        val dialog = source("ui/screens/FeedbackPanelDialog.kt")
        assertTrue(dialog.contains("compactLabel = true"))
        assertTrue(dialog.contains("label = \"耗时/分\""))
        assertFalse(dialog.contains("label = \"总耗时(分钟)\""))
        assertTrue(dialog.contains("基线 = 系统相机 + 通用剪辑 App"))
        assertTrue(dialog.contains("text = \"CueLens\""))
        assertTrue(dialog.contains("text = \"基线\""))

        val field = source("ui/components/CueComponents.kt")
        assertTrue(field.contains("compactLabel: Boolean = false"))
        assertTrue(field.contains("maxLines = 1, softWrap = false"))
    }

    @Test
    fun `edit studio top bar wraps into two rows on narrow phones`() {
        val src = source("ui/screens/EditStudioScreen.kt")
        assertTrue(src.contains("BoxWithConstraints(modifier = Modifier.fillMaxWidth())"))
        assertTrue(src.contains("if (maxWidth < 420.dp)"))
        // 手机分支先渲染标题列 + 导出胶囊，再另起一行渲染其余三个入口
        val compactBranch = src.substringAfter("if (maxWidth < 420.dp)").substringBefore("} else {")
        assertTrue(compactBranch.contains("exportPill()"))
        assertTrue(compactBranch.contains("transparencyPill()"))
        assertTrue(compactBranch.contains("relayPill()"))
        assertTrue(compactBranch.contains("shootPill()"))
    }

    @Test
    fun `batch export chips derive from snapshot list contents instead of stale remember key`() {
        // 回归：selectedAspects 是 SnapshotStateList，remember(selectedAspects) 只看实例引用，
        // 导致勾选 ✓ 与「导出所选画幅（N 个）」计数不随勾选变化（状态不同步）。
        val src = source("ui/screens/EditStudioExportAndStyle.kt")
        val section = src.substringAfter("internal fun BatchExportSection(")
        assertTrue(section.contains("val selectedSet = selectedAspects.toSet()"))
        assertTrue(section.contains("val normalizedCount = BatchExportLogic.normalizeSelection(selectedAspects).size"))
        assertFalse(section.contains("val selectedSet = remember("))
        assertFalse(section.contains("remember(selectedSet)"))
    }

    @Test
    fun `telemetry dashboard shows placeholders instead of fabricated numbers when no records`() {
        val src = source("ui/screens/ProDialogs.kt")
        assertTrue(src.contains("val hasRecords = records.isNotEmpty()"))
        assertTrue(src.contains("label = \"带宽节省（遥测实测）\""))
        assertTrue(src.contains("if (hasRecords) String.format(Locale.US, \"%.2f%%\", avgSavedPct) else \"—\""))
        assertTrue(src.contains("if (hasRecords) \"\${p50EdgeMs} / \${p95EdgeMs}ms\" else \"—\""))
        assertTrue(src.contains("label = \"云端均值\""))
        assertFalse(src.contains("ms端均"))
        assertFalse(src.contains("if (records.isEmpty()) 99.9f"))
    }

    @Test
    fun `innovation cards prevent truncation and exclude route interstitials from redaction and multicam`() {
        val travelogue = source("ui/screens/TravelogueDialog.kt")
        assertTrue(travelogue.contains("TextOverflow.Ellipsis"))
        assertTrue(travelogue.contains(".weight(1f)"))

        val styleDna = source("ui/components/StyleDnaCard.kt")
        assertFalse(styleDna.contains("\"自动统计\""))

        val vm = source("ui/MainViewModel.kt")
        assertTrue(vm.contains("it.includeInEdit && it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE"))

        val studio = source("ui/screens/EditStudioScreen.kt")
        val multicam = studio.substringAfter("private fun EditMulticamSection(").substringBefore("private fun EditSoundHighlightSection(")
        assertTrue(multicam.contains("TravelogueEngineInfo.MEDIA_SOURCE_TYPE"))
    }

    @Test
    fun `preview hud chips wrap inside bounded width instead of covering sequence toggle`() {
        // 回归：画幅 + LUT + 人脸豁免 + 脱敏 + 序号同时出现时，右上角标识行会向左溢出盖住「单段 / 整片」切换；
        // 现改为按播放器宽度折行的 FlowRow，并限制最大宽度。
        val src = source("ui/components/VideoClipPreviewPlayer.kt")
        assertTrue(src.contains("@kotlin.OptIn(ExperimentalLayoutApi::class)"))
        assertTrue(src.contains(".widthIn(max = maxWidth * 0.56f)"))
        val chips = src.substringAfter("// 监视器右上角").substringBefore("// AI 声明角标")
        assertTrue(chips.contains("FlowRow("))
        assertTrue(chips.contains("verticalArrangement = Arrangement.spacedBy(4.dp)"))
        assertTrue(chips.substringBefore("if (aspectRatio").contains("FlowRow("))
    }

    @Test
    fun `export success separates gallery entry from app private working copy`() {
        // 回归：导出成功后 outputPath 是应用私有目录里的工作副本，不能只展示该路径却宣称已保存至系统相册。
        val src = source("ui/screens/EditStudioExportAndStyle.kt")
        val success = src.substringAfter("is ExportStatus.Success ->").substringBefore("is ExportStatus.Failed ->")
        assertTrue(success.contains("已导出并保存至系统相册（Movies/CueLens）"))
        assertTrue(success.contains("相册条目："))
        assertTrue(success.contains("本地工作副本："))
        assertFalse(success.contains("已导出并直接保存至系统相册"))
    }

    @Test
    fun `offline transcription ready pill uses correct copy`() {
        val src = source("ui/screens/EditStudioExportAndStyle.kt")
        assertTrue(src.contains("离线听写就绪"))
        assertFalse(src.contains("离线听力就绪"))
    }

    @Test
    fun `pre publish entry label fits one line on narrow phones`() {
        // 回归：原「发布前合规总检 · 事实 / AI 声明 / 脱敏 / 字幕 / 版权一键体检」在 411dp 宽手机单行按钮里被截成「版权一」，
        // 逐字缩短后仍截断，最终改为不依赖枚举分项、能完整显示在单行内的短标签。
        val src = source("ui/screens/EditStudioExportAndStyle.kt")
        // 任务卡 08：原意检查并入发布前检查后不再硬编码分项数量（避免每加一项就改文案）；保持单行可完整显示。
        assertTrue(src.contains("发布前合规总检（逐项体检与去处理）"))
        assertFalse(src.contains("版权一键体检"))
        assertFalse(src.contains("发布前合规总检（事实 / AI 声明 / 脱敏 / 字幕 / 版权）"))
    }

    @Test
    fun `phone and tablet expose ledger style and publishing actions`() {
        for (layout in listOf("Phone", "Tablet")) {
            val workspace = source("ui/screens/EditStudio${layout}Workspace.kt")
            for (action in listOf("showFactLedger", "showReferenceStyleDialog", "showReleasePack", "showPrePublishCheck")) {
                assertTrue("$layout missing $action", workspace.contains("session.$action = true"))
            }
            assertTrue(workspace.contains("crossPendingCount = derived.factLedger.pendingIssueCount"))
        }
    }

    @Test
    fun `studio pill prevents icon text overlap and ui uses minimalist line icons instead of emojis`() {
        val studioComp = source("ui/components/StudioComponents.kt")
        val pillFn = studioComp.substringAfter("fun StudioPill(").substringBefore("data class StudioNavItem")
        assertTrue(pillFn.contains("Row("))
        assertTrue(pillFn.contains("verticalAlignment = Alignment.CenterVertically"))

        val voiceRow = source("ui/components/VoiceCommandComponents.kt")
        assertTrue(voiceRow.contains("Row(verticalAlignment = Alignment.CenterVertically)"))
        assertTrue(voiceRow.contains("Modifier.weight(1f, fill = false)"))

        val compare = source("ui/screens/VersionCompareDialog.kt")
        val applyBlock = compare.substringAfter("onClick = onApply").substringBefore("} else {")
        assertTrue(applyBlock.contains("Row(verticalAlignment = Alignment.CenterVertically)"))

        val forbiddenEmojis = listOf("✨", "🎬", "🎵", "🌐", "🎯")
        val checkedFiles = listOf(
            "ui/screens/CameraCueScreen.kt",
            "ui/screens/ProjectsScreen.kt",
            "ui/screens/EditStudioScreen.kt",
            "ui/components/NleTimelineEditor.kt",
            "ui/screens/SemanticAlbumScreen.kt"
        )
        for (rel in checkedFiles) {
            val codeOnly = source(rel).lines()
                .filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") }
                .joinToString("\n")
            for (emoji in forbiddenEmojis) {
                assertFalse("$rel 不应包含彩色 emoji $emoji", codeOnly.contains(emoji))
            }
        }
    }
}
