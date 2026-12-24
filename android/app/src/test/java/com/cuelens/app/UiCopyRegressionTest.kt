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
