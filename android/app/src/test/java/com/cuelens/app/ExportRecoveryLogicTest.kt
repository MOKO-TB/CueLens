package com.cuelens.app

import com.cuelens.app.export.BatchExportLogic
import com.cuelens.app.export.ExportRecoveryLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S01 导出失败可恢复纯逻辑回归：
 * - 识别 c2.goldfish.h264.decoder 的 obsolete surface / err 0xe/14 / Released state 等失败特征；
 * - 兼容重试最多一次，且不把源素材缺失 / 相册拒绝 / 普通校验失败当作可重试；
 * - 唯一临时输出与不覆盖旧成片的最终命名；
 * - 统一「合成失败」前缀，避免与「本地成功但相册失败」混淆。
 */
class ExportRecoveryLogicTest {

    private val baselineLogcat = """
        W TransformerInternal: Export error after export ended
        W TransformerInternal: androidx.media3.transformer.ExportException: Codec exception: CodecInfo{type=VideoDecoder, configurationFormat={width=1920, height=1080, frame-rate=30.0}, name=c2.goldfish.h264.decoder}
        E MediaCodec: Codec reported err 0xe/14 (Unknown error -14), actionCode 0, while in state 6/STARTED
        E MediaCodec: Invalid to call at Released state; only valid in executing state
    """.trimIndent()

    @Test
    fun `obsolete surface and decoder release failures are recognized`() {
        val samples = listOf(
            baselineLogcat,
            "Export error after export ended",
            "E/MediaCodec: rendering to non-initialized(obsolete) surface",
            "CodecException: Codec reported err 0xe/14 (Unknown error -14)",
            "Invalid to call at Released state; only valid in executing state",
            "Codec exception: name=c2.goldfish.h264.decoder"
        )
        samples.forEach { msg ->
            assertTrue("应识别为可兼容重试的解码器 surface 失败：$msg", ExportRecoveryLogic.isCodecSurfaceFailure(msg))
        }
    }

    @Test
    fun `ordinary failures are not classified as codec surface failures`() {
        val samples = listOf(
            null,
            "",
            "没有可导出的本地视频文件，请先拍摄至少一段素材",
            "无法导出：源文件缺失或为空",
            "无法保证补充画面脱敏：补充素材无法解码出有效画面帧",
            "写入系统相册失败：用户拒绝",
            "成片时长无效",
            "无法解析成片容器"
        )
        samples.forEach { msg ->
            assertFalse("普通失败不应触发兼容重试：$msg", ExportRecoveryLogic.isCodecSurfaceFailure(msg))
        }
    }

    @Test
    fun `compatibility retry budget is at most one`() {
        assertEquals(1, ExportRecoveryLogic.MAX_COMPATIBILITY_RETRIES)
        assertTrue(ExportRecoveryLogic.shouldRetryWithCompatibility(baselineLogcat, retriesUsed = 0))
        assertFalse("已用掉一次兼容重试后不得再次重试", ExportRecoveryLogic.shouldRetryWithCompatibility(baselineLogcat, retriesUsed = 1))
        assertFalse(ExportRecoveryLogic.shouldRetryWithCompatibility(baselineLogcat, retriesUsed = 2))
        assertFalse(ExportRecoveryLogic.shouldRetryWithCompatibility("源素材文件缺失", retriesUsed = 0))
        assertFalse(ExportRecoveryLogic.shouldRetryWithCompatibility(null, retriesUsed = 0))
    }

    @Test
    fun `temp file name is unique hidden and keeps aspect tag`() {
        val a = ExportRecoveryLogic.tempFileName(1000L, "abc123", "")
        val b = ExportRecoveryLogic.tempFileName(1000L, "abc123", "16x9")
        assertTrue(a.startsWith(ExportRecoveryLogic.TEMP_FILE_PREFIX))
        assertTrue(a.endsWith(".mp4"))
        assertTrue(a.startsWith(".") && a != b)
        assertTrue(b.contains("_16x9"))
        assertFalse(a.contains("/") || a.contains("\\"))
        assertEquals(".cuelens_export_tmp_1000_run.mp4", ExportRecoveryLogic.tempFileName(1000L, "", ""))
    }

    @Test
    fun `final file name never overwrites an existing successful export`() {
        val first = ExportRecoveryLogic.finalFileName(1000L, "") { false }
        assertEquals("cuelens_1000.mp4", first)
        assertEquals("cuelens_1000_16x9.mp4", ExportRecoveryLogic.finalFileName(1000L, "16x9") { false })

        val existing = mutableSetOf("cuelens_1000.mp4", "cuelens_1000_2.mp4")
        val next = ExportRecoveryLogic.finalFileName(1000L, "") { it in existing }
        assertEquals("cuelens_1000_3.mp4", next)
        assertFalse(next in existing)

        val taggedExisting = mutableSetOf("cuelens_1000_9x16.mp4")
        assertEquals(
            "cuelens_1000_9x16_2.mp4",
            ExportRecoveryLogic.finalFileName(1000L, "9x16") { it in taggedExisting }
        )
    }

    @Test
    fun `final name matches batch export naming and keeps extension`() {
        listOf("", "16x9", "9x16", "1x1", "3x4").forEach { tag ->
            val expected = BatchExportLogic.buildExportFileName(42L, tag)
            assertEquals(expected, ExportRecoveryLogic.finalFileName(42L, tag) { false })
            assertTrue(expected.endsWith(".mp4"))
        }
    }

    @Test
    fun `composition failure prefix is unified without duplication`() {
        assertEquals("合成失败：本地导出失败：codec", ExportRecoveryLogic.formatCompositionFailure("本地导出失败：codec"))
        assertEquals("合成失败：未知错误", ExportRecoveryLogic.formatCompositionFailure(null))
        assertEquals("合成失败：换画面导出失败：x", ExportRecoveryLogic.formatCompositionFailure("合成失败：换画面导出失败：x"))
        assertEquals("换画面导出失败：x", ExportRecoveryLogic.formatCompositionFailure("换画面导出失败：x"))
    }

    @Test
    fun `throwable chain surfaces decoder cause hidden behind asset loader error`() {
        val root = IllegalStateException("Invalid to call at Released state; only valid in executing state")
        val codec = Exception(
            "Codec exception: CodecInfo{type=VideoDecoder, configurationFormat={width=1920, height=1080}, name=c2.goldfish.h264.decoder}",
            root
        )
        val outer = Exception("Asset loader error", codec)
        val chain = ExportRecoveryLogic.throwableChain(outer)
        assertTrue(chain.contains("Asset loader error"))
        assertTrue(chain.contains("c2.goldfish.h264.decoder"))
        assertTrue("cause 链必须能识别为可重试", ExportRecoveryLogic.shouldRetryWithCompatibility(chain, retriesUsed = 0))
        // 横幅原因取最具体的 cause，不显示外层笼统的 Asset loader error
        assertEquals(
            "Invalid to call at Released state; only valid in executing state",
            ExportRecoveryLogic.failureDetail(outer)
        )

        // 若 cause 链只有超长 CodecInfo，压缩成解码器名称
        val codecOnly = Exception(
            "Codec exception: CodecInfo{type=VideoDecoder, configurationFormat={width=1920, height=1080}, name=c2.goldfish.h264.decoder}"
        )
        assertEquals(
            "解码器异常（c2.goldfish.h264.decoder）",
            ExportRecoveryLogic.failureDetail(codecOnly)
        )
        // 无 cause 时回退到 errorCodeName / 未知错误
        assertEquals("ERROR_CODE_IO_UNSPECIFIED", ExportRecoveryLogic.failureDetail(null, "ERROR_CODE_IO_UNSPECIFIED"))
        assertEquals("未知错误", ExportRecoveryLogic.failureDetail(null, null))
    }

    @Test
    fun `gallery failure fallback reason never blank`() {
        assertEquals("写入系统相册失败（未返回具体原因）", ExportRecoveryLogic.formatGalleryFailure(null))
        assertEquals("写入系统相册失败（未返回具体原因）", ExportRecoveryLogic.formatGalleryFailure("   "))
        assertEquals("系统相册拒绝创建条目", ExportRecoveryLogic.formatGalleryFailure("系统相册拒绝创建条目"))
    }
}
