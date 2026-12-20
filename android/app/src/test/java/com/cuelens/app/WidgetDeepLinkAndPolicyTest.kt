package com.cuelens.app

import com.cuelens.app.WidgetTestFixtures.NOW
import com.cuelens.app.WidgetTestFixtures.fullSnapshot
import com.cuelens.app.widget.WidgetAction
import com.cuelens.app.widget.WidgetAppearance
import com.cuelens.app.widget.WidgetChecklistFocus
import com.cuelens.app.widget.WidgetConfig
import com.cuelens.app.widget.WidgetDeepLinkSpec
import com.cuelens.app.widget.WidgetDestination
import com.cuelens.app.widget.WidgetKind
import com.cuelens.app.widget.WidgetLayoutPolicy
import com.cuelens.app.widget.WidgetLayoutTier
import com.cuelens.app.widget.WidgetPalettes
import com.cuelens.app.widget.WidgetPanel
import com.cuelens.app.widget.WidgetRefreshMode
import com.cuelens.app.widget.WidgetRefreshPolicy
import com.cuelens.app.widget.WidgetSignature
import com.cuelens.app.widget.WidgetTextFormatter
import com.cuelens.app.widget.WidgetThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetDeepLinkAndPolicyTest {

    // ------------------------------------------------------------------
    // Deep Link 与旧版 extra 兼容
    // ------------------------------------------------------------------

    @Test
    fun `deep link uri round trips every destination`() {
        WidgetDestination.entries.forEach { destination ->
            val action = if (destination == WidgetDestination.CAMERA_SLOT) {
                WidgetAction(destination, 42L)
            } else {
                WidgetAction(destination)
            }
            val uri = WidgetDeepLinkSpec.buildUri(action, WidgetKind.PROGRESS)
            assertTrue(uri.startsWith("cuelens://widget/open?"))
            val parsed = WidgetDeepLinkSpec.parse(uri)
            assertNotNull("应能解析 $uri", parsed)
            assertEquals(destination, parsed!!.destination)
            assertEquals("progress", parsed.sourceKey)
            if (destination == WidgetDestination.CAMERA_SLOT) {
                assertEquals(42L, parsed.slotId)
            } else {
                assertNull(parsed.slotId)
            }
        }
    }

    @Test
    fun `deep link parser tolerates parameter order and case but normalizes missing slot`() {
        val parsed = WidgetDeepLinkSpec.parse("CUELENS://WIDGET/open?src=quick&slot=7&target=camera_slot")
        assertNotNull(parsed)
        assertEquals(WidgetDestination.CAMERA_SLOT, parsed!!.destination)
        assertEquals(7L, parsed.slotId)
        assertEquals("quick", parsed.sourceKey)

        val missingSlot = WidgetDeepLinkSpec.parse("cuelens://widget/open?target=camera_slot")
        assertEquals(WidgetDestination.CAMERA, missingSlot?.destination)
        assertNull(missingSlot?.slotId)

        val badSlot = WidgetDeepLinkSpec.parse("cuelens://widget/open?target=camera_slot&slot=abc")
        assertEquals(WidgetDestination.CAMERA, badSlot?.destination)

        val negativeSlot = WidgetDeepLinkSpec.parse("cuelens://widget/open?target=camera_slot&slot=-5")
        assertEquals(WidgetDestination.CAMERA, negativeSlot?.destination)

        val slotOnPage = WidgetDeepLinkSpec.parse("cuelens://widget/open?target=edit&slot=9")
        assertEquals(WidgetDestination.EDIT, slotOnPage?.destination)
        assertNull(slotOnPage?.slotId)

        val badSource = WidgetDeepLinkSpec.parse("cuelens://widget/open?target=edit&src=bad%20src!")
        assertEquals(WidgetDestination.EDIT, badSource?.destination)
        assertNull(badSource?.sourceKey)
    }

    @Test
    fun `deep link parser rejects invalid or unknown uris`() {
        assertNull(WidgetDeepLinkSpec.parse(null))
        assertNull(WidgetDeepLinkSpec.parse(""))
        assertNull(WidgetDeepLinkSpec.parse("cuelens://widget/open?target=nope"))
        assertNull(WidgetDeepLinkSpec.parse("cuelens://other/open?target=edit"))
        assertNull(WidgetDeepLinkSpec.parse("cuelens://widget/other?target=edit"))
        assertNull(WidgetDeepLinkSpec.parse("https://widget/open?target=edit"))
        assertNull(WidgetDeepLinkSpec.parse("cuelens://widget/open?src=quick"))
        assertNull(WidgetDeepLinkSpec.parse("cuelens://widget/open?=edit&target="))
        // 缺少等号的片段被忽略，但其余有效参数仍可解析
        assertEquals(
            WidgetDestination.TELEMETRY,
            WidgetDeepLinkSpec.parse("cuelens://widget/open?broken&target=telemetry")?.destination
        )
        assertEquals(
            WidgetDestination.TELEMETRY,
            WidgetDeepLinkSpec.parse("cuelens://widget/open?target=telemetry&broken")?.destination
        )
    }

    @Test
    fun `legacy quick widget extras map to destinations`() {
        assertEquals(WidgetDestination.CAMERA_PRO, WidgetDeepLinkSpec.fromLegacyExtras("CAMERA", true)?.destination)
        assertTrue(WidgetDeepLinkSpec.fromLegacyExtras("CAMERA", true)!!.destination.openProCamera)
        assertEquals(WidgetDestination.CAMERA, WidgetDeepLinkSpec.fromLegacyExtras("CAMERA", false)?.destination)
        assertEquals(WidgetDestination.CAMERA, WidgetDeepLinkSpec.fromLegacyExtras("camera", false)?.destination)
        assertEquals(WidgetDestination.EDIT, WidgetDeepLinkSpec.fromLegacyExtras("EDIT", true)?.destination)
        assertFalse(WidgetDeepLinkSpec.fromLegacyExtras("EDIT", true)!!.destination.openProCamera)
        assertEquals(WidgetDestination.ALBUM, WidgetDeepLinkSpec.fromLegacyExtras("ALBUM", false)?.destination)
        assertEquals(WidgetDestination.PROJECTS, WidgetDeepLinkSpec.fromLegacyExtras("PROJECTS", false)?.destination)
        assertNull(WidgetDeepLinkSpec.fromLegacyExtras(null, false))
        assertNull(WidgetDeepLinkSpec.fromLegacyExtras("UNKNOWN", false))
    }

    @Test
    fun `resolve prefers deep link then legacy extras then explicit target or panel`() {
        val gapUri = WidgetDeepLinkSpec.buildUri(WidgetAction(WidgetDestination.GAP_REPORT), WidgetKind.CHECKLIST)
        val fromUri = WidgetDeepLinkSpec.resolve(
            dataUri = gapUri,
            legacyTab = "CAMERA",
            legacyOpenProCamera = true,
            extraTarget = "telemetry",
            extraSlotId = 55L,
            extraPanel = "feedback"
        )
        assertEquals(WidgetDestination.GAP_REPORT, fromUri?.destination)
        assertEquals("checklist", fromUri?.sourceKey)

        val legacy = WidgetDeepLinkSpec.resolve(null, "CAMERA", true)
        assertEquals(WidgetDestination.CAMERA_PRO, legacy?.destination)

        val byTarget = WidgetDeepLinkSpec.resolve(null, null, false, extraTarget = "telemetry")
        assertEquals(WidgetDestination.TELEMETRY, byTarget?.destination)

        val bySlot = WidgetDeepLinkSpec.resolve(null, null, false, extraTarget = "camera_slot", extraSlotId = 88L)
        assertEquals(WidgetDestination.CAMERA_SLOT, bySlot?.destination)
        assertEquals(88L, bySlot?.slotId)

        val slotWithoutId = WidgetDeepLinkSpec.resolve(null, null, false, extraTarget = "camera_slot")
        assertEquals(WidgetDestination.CAMERA, slotWithoutId?.destination)

        val byPanel = WidgetDeepLinkSpec.resolve(
            null, null, false,
            extraTarget = "bogus",
            extraPanel = WidgetPanel.FEEDBACK.key,
            extraSource = "insights"
        )
        assertEquals(WidgetDestination.FEEDBACK, byPanel?.destination)
        assertEquals("insights", byPanel?.sourceKey)

        assertNull(WidgetDeepLinkSpec.resolve(null, null, false, extraTarget = "bogus", extraPanel = "unknown"))
        assertNull(WidgetDeepLinkSpec.resolve(null, null, false))
    }

    @Test
    fun `pending intent request codes are deterministic non-negative and unique per widget and destination`() {
        val codes = mutableSetOf<Int>()
        WidgetDestination.entries.forEach { destination ->
            assertEquals(
                WidgetDeepLinkSpec.pendingIntentRequestCode(7, destination),
                WidgetDeepLinkSpec.pendingIntentRequestCode(7, destination)
            )
        }
        for (widgetId in 1..20) {
            WidgetDestination.entries.forEach { destination ->
                val code = WidgetDeepLinkSpec.pendingIntentRequestCode(widgetId, destination)
                assertTrue(code >= 0)
                assertTrue("requestCode 冲突: widget=$widgetId dest=$destination", codes.add(code))
            }
        }
        assertEquals(20 * WidgetDestination.entries.size, codes.size)
    }

    @Test
    fun `widget action normalization drops invalid or irrelevant slots`() {
        assertEquals(WidgetDestination.CAMERA, WidgetAction.camera(null).destination)
        assertEquals(WidgetDestination.CAMERA, WidgetAction.camera(0L).destination)
        assertEquals(WidgetDestination.CAMERA, WidgetAction.camera(-3L).destination)
        assertEquals(WidgetAction(WidgetDestination.CAMERA_SLOT, 5L), WidgetAction.camera(5L))
        assertEquals(WidgetAction(WidgetDestination.EDIT), WidgetAction(WidgetDestination.EDIT, 99L).normalized())
        assertEquals("camera_slot:5", WidgetAction.camera(5L).key)
        assertEquals("edit", WidgetAction(WidgetDestination.EDIT, 99L).key)
        assertEquals(
            "cuelens://widget/open?target=edit&src=story",
            WidgetDeepLinkSpec.buildUri(WidgetAction(WidgetDestination.EDIT, 99L), WidgetKind.STORY)
        )
        assertEquals("CAMERA", WidgetDeepLinkSpec.legacyTabName(WidgetDestination.CAMERA_SLOT))
        assertNull(WidgetDeepLinkSpec.legacyTabName(WidgetDestination.GAP_REPORT))
        assertTrue(WidgetDeepLinkSpec.legacyOpenProCamera(WidgetDestination.CAMERA_PRO))
        assertFalse(WidgetDeepLinkSpec.legacyOpenProCamera(WidgetDestination.CAMERA))
    }

    @Test
    fun `widget kinds map to provider classes and picker metadata`() {
        WidgetKind.entries.forEach { kind ->
            assertEquals(kind, WidgetKind.fromProviderClassName("com.cuelens.app.widget.${kind.providerSimpleName}"))
            assertEquals(kind, WidgetKind.fromKeySafe(kind.key))
            assertEquals(kind, WidgetKind.fromKeySafe(kind.name))
            assertTrue(kind.pickerLabel.startsWith("CueLens "))
            assertTrue(kind.pickerDescription.isNotBlank())
            assertEquals(5, WidgetKind.entries.size)
        }
        assertNull(WidgetKind.fromProviderClassName("com.example.OtherProvider"))
        assertNull(WidgetKind.fromKeySafe("bogus"))
        assertTrue(WidgetKind.CHECKLIST.supportsChecklistFocus)
        assertFalse(WidgetKind.QUICK.supportsChecklistFocus)
        assertFalse(WidgetKind.STORY.supportsChecklistFocus)
    }

    // ------------------------------------------------------------------
    // 响应式分档
    // ------------------------------------------------------------------

    @Test
    fun `layout policy selects compact wide and large tiers at boundaries`() {
        WidgetKind.entries.forEach { kind ->
            val specs = WidgetLayoutPolicy.responsiveSpecs(kind)
            assertEquals(listOf(WidgetLayoutTier.COMPACT, WidgetLayoutTier.WIDE, WidgetLayoutTier.LARGE), specs.map { it.tier })
            assertEquals(listOf(110f, 250f, 250f), specs.map { it.widthDp })
            assertEquals(listOf(110f, 110f, 160f), specs.map { it.heightDp })
        }
        assertEquals(WidgetLayoutTier.COMPACT, WidgetLayoutPolicy.tierFor(110f, 110f))
        assertEquals(WidgetLayoutTier.COMPACT, WidgetLayoutPolicy.tierFor(249f, 110f))
        assertEquals(WidgetLayoutTier.COMPACT, WidgetLayoutPolicy.tierFor(249.9f, 220f))
        assertEquals(WidgetLayoutTier.WIDE, WidgetLayoutPolicy.tierFor(250f, 110f))
        assertEquals(WidgetLayoutTier.WIDE, WidgetLayoutPolicy.tierFor(250f, 149.9f))
        assertEquals(WidgetLayoutTier.LARGE, WidgetLayoutPolicy.tierFor(250f, 150f))
        assertEquals(WidgetLayoutTier.LARGE, WidgetLayoutPolicy.tierFor(360f, 260f))
        assertEquals(WidgetLayoutTier.COMPACT, WidgetLayoutPolicy.tierFor(Float.NaN, Float.POSITIVE_INFINITY))
        assertEquals(WidgetLayoutTier.COMPACT, WidgetLayoutPolicy.tierFor(-10f, -20f))
    }

    @Test
    fun `layout policy reads smallest positive dimensions from widget options`() {
        assertEquals(110f to 110f, WidgetLayoutPolicy.sizeFromOptions(110, 110, 300, 200))
        assertEquals(250f to 110f, WidgetLayoutPolicy.sizeFromOptions(0, 0, 250, 110))
        assertEquals(300f to 180f, WidgetLayoutPolicy.sizeFromOptions(300, 180, 0, 0))
        assertEquals(0f to 0f, WidgetLayoutPolicy.sizeFromOptions(0, 0, 0, 0))
        assertEquals(130f to 140f, WidgetLayoutPolicy.sizeFromOptions(320, 260, 130, 140))
    }

    // ------------------------------------------------------------------
    // 深浅色 / 刷新策略 / 签名
    // ------------------------------------------------------------------

    @Test
    fun `theme resolver honours instance appearance app theme and system night`() {
        assertTrue(WidgetThemeResolver.isDark(WidgetAppearance.DARK, "LIGHT", false))
        assertFalse(WidgetThemeResolver.isDark(WidgetAppearance.LIGHT, "DARK", true))
        assertTrue(WidgetThemeResolver.isDark(WidgetAppearance.FOLLOW_APP, "DARK", false))
        assertFalse(WidgetThemeResolver.isDark(WidgetAppearance.FOLLOW_APP, "LIGHT", true))
        assertTrue(WidgetThemeResolver.isDark(WidgetAppearance.FOLLOW_APP, "SYSTEM", true))
        assertFalse(WidgetThemeResolver.isDark(WidgetAppearance.FOLLOW_APP, "SYSTEM", false))
        assertTrue(WidgetThemeResolver.isDark(WidgetAppearance.FOLLOW_APP, null, true))
        assertFalse(WidgetThemeResolver.isDark(WidgetAppearance.FOLLOW_APP, "unknown", false))
        assertTrue(WidgetThemeResolver.isDark(WidgetAppearance.FOLLOW_APP, "dark", false))

        assertEquals(WidgetPalettes.Dark, WidgetThemeResolver.resolve(WidgetAppearance.DARK, "LIGHT", false))
        assertEquals(WidgetPalettes.Light, WidgetThemeResolver.resolve(WidgetAppearance.FOLLOW_APP, "LIGHT", true))
    }

    @Test
    fun `palettes mirror cue palette tokens and semantic progress colors`() {
        assertFalse(WidgetPalettes.Light.isDark)
        assertTrue(WidgetPalettes.Dark.isDark)
        assertEquals(0xFFFFFFFF.toInt(), WidgetPalettes.Light.cardBackground)
        assertEquals(0xFF161922.toInt(), WidgetPalettes.Dark.cardBackground)
        assertEquals(0xFF111318.toInt(), WidgetPalettes.Light.inkPrimary)
        assertEquals(0xFFF5F7FA.toInt(), WidgetPalettes.Dark.inkPrimary)
        assertEquals(0xFF111318.toInt(), WidgetPalettes.Light.primaryButtonBackground)
        assertEquals(0xFFFFFFFF.toInt(), WidgetPalettes.Light.primaryButtonText)
        assertEquals(0xFFF5F7FA.toInt(), WidgetPalettes.Dark.primaryButtonBackground)
        assertEquals(0xFF111318.toInt(), WidgetPalettes.Dark.primaryButtonText)
        assertEquals(0xFF2563EB.toInt(), WidgetPalettes.Light.accentBlue)
        assertEquals(0xFF60A5FA.toInt(), WidgetPalettes.Dark.accentBlue)
        assertEquals(WidgetPalettes.Light.accentBlue, WidgetPalettes.Light.progressColor(0))
        assertEquals(WidgetPalettes.Light.accentBlue, WidgetPalettes.Light.progressColor(99))
        assertEquals(WidgetPalettes.Light.accentEmeraldInk, WidgetPalettes.Light.progressColor(100))
        assertEquals(WidgetPalettes.Light.accentEmeraldInk, WidgetPalettes.Light.progressColor(150))
        assertEquals(WidgetPalettes.Dark.accentBlue, WidgetPalettes.Dark.progressColor(-5))
        assertEquals(WidgetPalettes.Dark.accentEmeraldInk, WidgetPalettes.Dark.progressColor(100))
    }

    @Test
    fun `refresh policy skips duplicate smart renders but honours force and periodic`() {
        assertTrue(WidgetRefreshPolicy.shouldRender(true, WidgetRefreshMode.SMART, "sig", "sig"))
        assertTrue(WidgetRefreshPolicy.shouldRender(true, WidgetRefreshMode.PERIODIC, "sig", "sig"))
        assertTrue(WidgetRefreshPolicy.shouldRender(false, WidgetRefreshMode.SMART, null, "sig"))
        assertTrue(WidgetRefreshPolicy.shouldRender(false, WidgetRefreshMode.SMART, "old", "new"))
        assertFalse(WidgetRefreshPolicy.shouldRender(false, WidgetRefreshMode.SMART, "same", "same"))
        assertTrue(WidgetRefreshPolicy.shouldRender(false, WidgetRefreshMode.PERIODIC, "same", "same"))
    }

    @Test
    fun `content signature changes with data config palette and widget kind`() {
        val snapshot = fullSnapshot()
        val base = WidgetSignature.compute(WidgetKind.PROGRESS, snapshot, WidgetConfig(), false)
        assertEquals(base, WidgetSignature.compute(WidgetKind.PROGRESS, fullSnapshot(), WidgetConfig(), false))
        assertNotEquals(base, WidgetSignature.compute(WidgetKind.PROGRESS, snapshot.copy(clipCount = 3), WidgetConfig(), false))
        assertNotEquals(base, WidgetSignature.compute(WidgetKind.PROGRESS, snapshot, WidgetConfig(), true))
        assertNotEquals(base, WidgetSignature.compute(WidgetKind.QUICK, snapshot, WidgetConfig(), false))
        assertNotEquals(
            base,
            WidgetSignature.compute(
                WidgetKind.PROGRESS,
                snapshot,
                WidgetConfig(appearance = WidgetAppearance.DARK),
                false
            )
        )
        assertNotEquals(
            base,
            WidgetSignature.compute(
                WidgetKind.PROGRESS,
                snapshot,
                WidgetConfig(refreshMode = WidgetRefreshMode.PERIODIC),
                false
            )
        )
        assertNotEquals(
            base,
            WidgetSignature.compute(
                WidgetKind.PROGRESS,
                snapshot,
                WidgetConfig(checklistFocus = WidgetChecklistFocus.FACTS_ONLY),
                false
            )
        )
    }

    @Test
    fun `widget config keys decode safely and ignore invalid stored values`() {
        assertEquals(WidgetAppearance.FOLLOW_APP, WidgetAppearance.fromKeySafe(null))
        assertEquals(WidgetAppearance.FOLLOW_APP, WidgetAppearance.fromKeySafe("bogus"))
        assertEquals(WidgetAppearance.DARK, WidgetAppearance.fromKeySafe("dark"))
        assertEquals(WidgetRefreshMode.SMART, WidgetRefreshMode.fromKeySafe(null))
        assertEquals(WidgetRefreshMode.SMART, WidgetRefreshMode.fromKeySafe("bogus"))
        assertEquals(WidgetRefreshMode.PERIODIC, WidgetRefreshMode.fromKeySafe("periodic"))
        assertEquals(WidgetChecklistFocus.ALL, WidgetChecklistFocus.fromKeySafe(null))
        assertEquals(WidgetChecklistFocus.ALL, WidgetChecklistFocus.fromKeySafe("bogus"))
        assertEquals(WidgetChecklistFocus.GAPS_ONLY, WidgetChecklistFocus.fromKeySafe("gaps"))
        assertEquals(WidgetChecklistFocus.FACTS_ONLY, WidgetChecklistFocus.fromKeySafe("facts"))

        val config = WidgetConfig(
            appearance = WidgetAppearance.LIGHT,
            refreshMode = WidgetRefreshMode.PERIODIC,
            checklistFocus = WidgetChecklistFocus.GAPS_ONLY
        )
        assertEquals("light|periodic|gaps", config.signaturePart())
        assertEquals("follow_app|smart|all", WidgetConfig().signaturePart())
        WidgetAppearance.entries.forEach { assertTrue(it.hint.isNotBlank()) }
        WidgetRefreshMode.entries.forEach { assertTrue(it.hint.isNotBlank()) }
        WidgetChecklistFocus.entries.forEach { assertTrue(it.hint.isNotBlank()) }
    }

    // ------------------------------------------------------------------
    // 文案格式化
    // ------------------------------------------------------------------

    @Test
    fun `text formatter formats durations clock latency percent and satisfaction`() {
        assertEquals("0 秒", WidgetTextFormatter.formatDuration(0L))
        assertEquals("0 秒", WidgetTextFormatter.formatDuration(-100L))
        assertEquals("1 秒", WidgetTextFormatter.formatDuration(999L))
        assertEquals("45 秒", WidgetTextFormatter.formatDuration(45_000L))
        assertEquals("59 秒", WidgetTextFormatter.formatDuration(59_400L))
        assertEquals("1 分 00 秒", WidgetTextFormatter.formatDuration(59_600L))
        assertEquals("1 分 12 秒", WidgetTextFormatter.formatDuration(72_000L))

        assertEquals("0:00", WidgetTextFormatter.formatClock(0L))
        assertEquals("1:12", WidgetTextFormatter.formatClock(72_000L))
        assertEquals("1:01:01", WidgetTextFormatter.formatClock(3_661_000L))
        assertEquals("0:00", WidgetTextFormatter.formatClock(-5_000L))

        assertEquals("0 ms", WidgetTextFormatter.formatLatency(-5L))
        assertEquals("42 ms", WidgetTextFormatter.formatLatency(42L))
        assertEquals("999 ms", WidgetTextFormatter.formatLatency(999L))
        assertEquals("2.4 s", WidgetTextFormatter.formatLatency(2_400L))

        assertEquals("95%", WidgetTextFormatter.formatPercent(95.4f))
        assertEquals("96%", WidgetTextFormatter.formatPercent(95.5f))
        assertEquals("100%", WidgetTextFormatter.formatPercent(120f))
        assertEquals("0%", WidgetTextFormatter.formatPercent(-3f))
        assertEquals("—", WidgetTextFormatter.formatPercent(Float.NaN))
        assertEquals("—", WidgetTextFormatter.formatPercent(Float.POSITIVE_INFINITY))

        assertEquals("—", WidgetTextFormatter.formatSatisfaction(null))
        assertEquals("—", WidgetTextFormatter.formatSatisfaction(Float.NaN))
        assertEquals("4.5/5", WidgetTextFormatter.formatSatisfaction(4.5f))
        assertEquals("5.0/5", WidgetTextFormatter.formatSatisfaction(5f))
    }

    @Test
    fun `text formatter formats relative time file names and truncation`() {
        assertEquals("尚未记录", WidgetTextFormatter.formatRelativeTime(0L, NOW))
        assertEquals("刚刚", WidgetTextFormatter.formatRelativeTime(NOW - 30_000L, NOW))
        assertEquals("刚刚", WidgetTextFormatter.formatRelativeTime(NOW + 5_000L, NOW))
        assertEquals("1 分钟前", WidgetTextFormatter.formatRelativeTime(NOW - 60_000L, NOW))
        assertEquals("5 分钟前", WidgetTextFormatter.formatRelativeTime(NOW - 5 * 60_000L, NOW))
        assertEquals("3 小时前", WidgetTextFormatter.formatRelativeTime(NOW - 3 * 3_600_000L, NOW))
        assertEquals("2 天前", WidgetTextFormatter.formatRelativeTime(NOW - 2 * 86_400_000L, NOW))
        val older = WidgetTextFormatter.formatRelativeTime(NOW - 8 * 86_400_000L, NOW)
        assertTrue(Regex("\\d{2}-\\d{2} \\d{2}:\\d{2}").matches(older))

        assertEquals("xihu_final.mp4", WidgetTextFormatter.fileNameOnly("/storage/emulated/0/Movies/CueLens/xihu_final.mp4"))
        assertEquals("xihu_final.mp4", WidgetTextFormatter.fileNameOnly("C:\\exports\\xihu_final.mp4"))
        assertNull(WidgetTextFormatter.fileNameOnly(null))
        assertNull(WidgetTextFormatter.fileNameOnly("   "))
        assertNull(WidgetTextFormatter.fileNameOnly("/tmp/"))

        assertEquals("短句", WidgetTextFormatter.truncate("  短句  ", 10))
        assertEquals("第一行 第二行", WidgetTextFormatter.truncate("第一行\n第二行", 20))
        assertEquals("很长的真…", WidgetTextFormatter.truncate("很长的真实口述内容", 5))
        assertEquals(5, WidgetTextFormatter.truncate("很长的真实口述内容", 5).length)
        assertEquals("很", WidgetTextFormatter.truncate("很长", 1))
        assertEquals("", WidgetTextFormatter.truncate("很长", 0))
    }
}
