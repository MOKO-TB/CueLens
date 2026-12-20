package com.cuelens.app

import com.cuelens.app.model.SensitiveCategory
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.privacy.SensitiveCapabilityProbe
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.privacy.SensitiveRegionHeuristics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 能力边界与离线 OCR 探测结论的「诚实标注」护栏测试：
 * 若未来接入 OCR 模型或修改探测结论，必须同步更新这些断言与界面文案。
 */
class SensitiveCapabilityProbeTest {

    @Test
    fun ocrProbeConclusionIsHonestAndExplained() {
        assertFalse("当前离线环境未接入 OCR 模型，探测结论必须如实为 false", SensitiveCapabilityProbe.OCR_AVAILABLE)
        val probe = SensitiveCapabilityProbe.MODEL_PROBE_NOTE
        assertTrue(probe.contains("Sherpa-ONNX"))
        assertTrue(probe.contains("语音"))
        assertTrue(probe.contains("ML Kit"))
        assertTrue(probe.contains("Tesseract4Android"))
        assertTrue(probe.contains("PaddleOCR"))
        assertTrue(probe.contains("未接入 OCR"))
        assertTrue(SensitiveCapabilityProbe.ENGINE_LABEL.contains("启发式"))
        assertTrue(SensitiveCapabilityProbe.ENGINE_LABEL.contains("无 OCR"))
        assertTrue(SensitiveCapabilityProbe.SHORT_TAGLINE.contains("离线"))
        assertTrue(SensitiveCapabilityProbe.SHORT_TAGLINE.contains("不含 OCR"))
    }

    @Test
    fun licenseNotesMatchPublicFacts() {
        val license = SensitiveCapabilityProbe.LICENSE_NOTE
        assertTrue(license.contains("专有"))
        assertTrue(license.contains("Google APIs"))
        assertTrue(license.contains("Apache-2.0"))
        assertTrue(license.contains("联网下载"))
    }

    @Test
    fun boundaryNoteAndLimitationsCoverKeyRisks() {
        val boundary = SensitiveCapabilityProbe.BOUNDARY_NOTE
        assertTrue(boundary.contains("读不出"))
        assertTrue(boundary.contains("误报"))
        assertTrue(boundary.contains("漏检"))
        assertTrue(boundary.contains("人工核对"))
        assertTrue(boundary.contains("模板框"))

        val limits = SensitiveCapabilityProbe.LIMITATIONS
        assertTrue(limits.size >= 4)
        val all = limits.joinToString("\n")
        assertTrue(all.contains("OCR"))
        assertTrue(all.contains("人工"))
        assertTrue(all.contains("暗色模式"))
        assertTrue(all.contains("全屏"))
        assertTrue(all.contains("模板"))
        assertTrue(all.contains("${SensitiveRegionHeuristics.MAX_SAMPLE_FRAMES} 帧"))
        assertTrue(all.contains("${SensitiveRegionHeuristics.SAMPLE_FRAME_WIDTH}px"))
        assertTrue(all.contains("${SensitiveRedactionRules.MAX_AUTO_REGIONS_PER_CLIP} 个"))
        assertTrue(SensitiveCapabilityProbe.PROBE_FACTS.size >= 4)
    }

    @Test
    fun everyCategoryHasHonestDetectionNote() {
        assertEquals(SensitiveCategory.entries.toSet(), SensitiveCapabilityProbe.CATEGORY_NOTES.keys)
        SensitiveCategory.entries.forEach { cat ->
            val note = SensitiveCapabilityProbe.CATEGORY_NOTES[cat].orEmpty()
            assertTrue("类别 ${cat.name} 缺少检测依据说明", note.contains(cat.shortLabel) || note.contains(cat.displayName.take(2)))
            assertTrue("类别 ${cat.name} 的说明应提到局限或检测依据", note.length >= 30)
        }
        assertTrue(SensitiveCapabilityProbe.CATEGORY_NOTES.getValue(SensitiveCategory.LICENSE_PLATE).contains("读不出"))
        assertTrue(SensitiveCapabilityProbe.CATEGORY_NOTES.getValue(SensitiveCategory.SCREEN_NOTIFICATION).contains("暗色模式"))
    }

    @Test
    fun sensitiveRedactionSwitchDefaultsOnAndCanBeDisabled() {
        assertTrue("敏感信息脱敏默认开启", VlmConfig().sensitiveRedactionEnabled)
        assertFalse(VlmConfig(sensitiveRedactionEnabled = false).sensitiveRedactionEnabled)
        assertFalse(VlmConfig().copy(sensitiveRedactionEnabled = false).sensitiveRedactionEnabled)
        // 既有开关默认值不受影响
        assertTrue(VlmConfig().soundHighlightEnabled)
        assertFalse(VlmConfig().voiceEnhanceDspEnabled)
    }
}
