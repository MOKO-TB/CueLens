package com.cuelens.app

import com.cuelens.app.edge.semantic.MobileClipBpeTokenizer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 纯 Kotlin CLIP ByteLevel BPE 分词器单测：用真实 `tokenizer.json`（Xenova/mobileclip_s0，词表 49,408 / merges 48,894）
 * 对拍 Python `tokenizers` / 官方 open_clip tokenizer 的 32 组黄金 token id（含英文提示、中文、缩写、重音、
 * 空白归一化、emoji 与超长截断）。
 */
class MobileClipTokenizerTest {

    private fun goldenTexts(): List<JSONObject> = MobileClipTestData.texts()

    @Test
    fun `tokenizer matches golden ids for all real prompt texts`() {
        val tokenizer = MobileClipTestData.tokenizer
        val texts = goldenTexts()
        assertTrue("黄金文本数量应 ≥ 30", texts.size >= 30)
        for (t in texts) {
            val text = t.getString("text")
            val expected = MobileClipTestData.ints(t.getJSONArray("ids"))
            val actual = tokenizer.encodePadded(text)
            assertEquals("文本「${text.take(30)}」长度", 77, actual.size)
            assertArrayEquals("文本「${text.take(30)}」token id 不一致", expected, actual)
            // 黄金输入哈希与 Kotlin int32 小端序列化一致（GoldenLookupRunner 查表键）
            assertEquals(t.getString("inputIdsSha256"), MobileClipTestData.idsSha256(actual))
        }
    }

    @Test
    fun `encode returns unpadded bos tokens eos and truncates long text keeping eos`() {
        val tokenizer = MobileClipTestData.tokenizer
        assertEquals(49408, tokenizer.vocabSize)
        assertEquals(0, tokenizer.padId)
        assertEquals(77, tokenizer.contextLength)

        val short = tokenizer.encode("a photo of a parachute")
        assertEquals(49406, short.first())
        assertEquals(49407, short.last())
        assertEquals(7, short.size)
        val padded = tokenizer.encodePadded("a photo of a parachute")
        assertEquals(7, padded.count { it != 0 })
        assertEquals(49407, padded[6])
        assertTrue(padded.drop(7).all { it == 0 })

        val empty = tokenizer.encode("")
        assertArrayEquals(intArrayOf(49406, 49407), empty)
        val blank = tokenizer.encodePadded("   \t\n  ")
        assertEquals(49406, blank[0])
        assertEquals(49407, blank[1])
        assertTrue(blank.drop(2).all { it == 0 })

        val longIds = tokenizer.encode("word ".repeat(100))
        assertEquals(77, longIds.size)
        assertEquals(49406, longIds[0])
        assertEquals(49407, longIds[76])
        assertTrue("截断后第 2..76 位都应是真实内容 token（不含 pad 0）", longIds.drop(1).take(75).all { it != 0 })
        assertEquals(longIds.size, tokenizer.encodePadded("word ".repeat(100)).count { it != 0 })
    }

    @Test
    fun `normalization lowercases collapses unicode whitespace and applies nfc`() {
        val tokenizer = MobileClipTestData.tokenizer
        assertArrayEquals(tokenizer.encode("A Photo of a Church."), tokenizer.encode("a photo of a church."))
        assertArrayEquals(
            tokenizer.encode("  multiple   spaces\tand\nnewlines  "),
            tokenizer.encode("multiple spaces and newlines")
        )
        // NFC：分解形式 e + 组合重音 与预组合 é 归一化后一致
        assertArrayEquals(tokenizer.encode("café naïve résumé"), tokenizer.encode("cafe\u0301 nai\u0308ve re\u0301sume\u0301"))
        // 全角/不换行空格在归一化阶段折叠为半角空格
        assertArrayEquals(tokenizer.encode("a photo of a church"), tokenizer.encode("a\u00A0photo\u3000of\t a church"))
    }

    @Test
    fun `chinese and emoji text falls back to byte level tokens with eos`() {
        val tokenizer = MobileClipTestData.tokenizer
        val ids = tokenizer.encodePadded("咖啡")
        assertEquals(49406, ids[0])
        assertEquals(49407, ids[7])
        // 「咖啡」UTF-8 6 字节 → 6 个 byte-level token（BOS + 6 + EOS = 8 位）
        assertEquals(8, ids.count { it != 0 })
        assertEquals(49407, ids[7])
        // 中文类别名「降落伞」与黄金数据逐 id 一致
        val golden = goldenTexts().first { it.getString("text") == "降落伞" }
        val cnIds = tokenizer.encodePadded("降落伞")
        assertArrayEquals(MobileClipTestData.ints(golden.getJSONArray("ids")), cnIds)
        assertEquals(49406, cnIds[0])
        assertEquals(49407, cnIds[cnIds.count { it != 0 } - 1])
        assertTrue(cnIds.drop(cnIds.count { it != 0 }).all { it == 0 })
    }

    @Test
    fun `malformed tokenizer json is rejected with clear error`() {
        try {
            MobileClipBpeTokenizer.fromTokenizerJson("{}")
            fail("缺少 model 字段应抛异常")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("model"))
        }
        try {
            MobileClipBpeTokenizer.fromTokenizerJson("{not json")
            fail("非法 JSON 应抛异常")
        } catch (e: Exception) {
            assertTrue(e.message!!.isNotBlank())
        }
        val badType = """{"model":{"type":"WordPiece","vocab":{"a":0},"merges":[]}}"""
        try {
            MobileClipBpeTokenizer.fromTokenizerJson(badType)
            fail("非 BPE 应抛异常")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("BPE"))
        }
    }
}
