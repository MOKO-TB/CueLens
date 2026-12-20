package com.cuelens.app.edge.semantic

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/**
 * CLIP ByteLevel BPE 分词器的纯 Kotlin 实现（不依赖 Android），直接读取 HuggingFace `tokenizer.json`
 * （Xenova/mobileclip_s0 或官方导出的 CLIP tokenizer 转换件）。
 *
 * 与 Python `tokenizers` / 官方 open_clip tokenizer 对齐的处理流程：
 * 1. 归一化：NFC → 连续 Unicode 空白折叠为单个半角空格 → `lowercase(Locale.ROOT)`；
 * 2. 预切分：CLIP 正则 `'s|'t|'re|'ve|'m|'ll|'d|[\p{L}]+|[\p{N}]|[^\s\p{L}\p{N}]+`；
 * 3. ByteLevel：每个子词按 UTF-8 字节映射到 GPT-2 byte-level unicode 字符，末字符追加 `</w>`；
 * 4. BPE：按 `merges` 的先后顺序（rank 最小优先）循环合并相邻符号，未登录符号回退为 EOS/unk；
 * 5. 后处理：`[BOS] + tokens + [EOS]`，超过 [contextLength] 时保留前 76 位并把第 77 位改为 EOS；
 * 6. 填充：右侧补 pad id = 0 到 [contextLength]（与 `tokenizer_config.json` pad_token="!" 及官方
 *    `ClipTokenizer` 77 位补 0 输出一致）。
 *
 * 真实 `tokenizer.json`（49,408 词表 / 48,894 条 merges）解析一次约百毫秒级，建议进程内复用同一实例。
 */
class MobileClipBpeTokenizer private constructor(
    private val vocab: Map<String, Int>,
    private val mergeRanks: Map<String, Int>,
    private val bosId: Int,
    private val eosId: Int,
    val padId: Int,
    val contextLength: Int
) {
    private val byteEncoder: Array<String> = buildByteEncoder()

    val vocabSize: Int get() = vocab.size

    /** 编码为不填充的 token id 序列（含 BOS/EOS，已按上下文长度截断）。 */
    fun encode(text: String): IntArray {
        val normalized = normalize(text)
        val out = ArrayList<Int>(16)
        out.add(bosId)
        if (normalized.isNotEmpty()) {
            for (match in PRETOKEN_REGEX.findAll(normalized)) {
                val piece = match.value
                if (piece.isEmpty()) continue
                for (id in bpe(byteEncode(piece))) {
                    if (out.size >= contextLength - 1) break
                    out.add(id)
                }
                if (out.size >= contextLength - 1) break
            }
        }
        out.add(eosId)
        return out.toIntArray()
    }

    /** 编码为固定长度 [length]（默认 77）的 token id 数组，右侧补 [padId]。 */
    fun encodePadded(text: String, length: Int = contextLength): IntArray {
        val ids = encode(text)
        val out = IntArray(length) { padId }
        val n = minOf(ids.size, length)
        for (i in 0 until n) out[i] = ids[i]
        return out
    }

    private fun normalize(text: String): String {
        var s = Normalizer.normalize(text, Normalizer.Form.NFC)
        s = WHITESPACE_REGEX.replace(s, " ")
        return s.lowercase(Locale.ROOT)
    }

    private fun byteEncode(piece: String): List<String> {
        val bytes = piece.toByteArray(Charsets.UTF_8)
        val symbols = ArrayList<String>(bytes.size)
        for (b in bytes) symbols.add(byteEncoder[b.toInt() and 0xFF])
        if (symbols.isNotEmpty()) {
            symbols[symbols.size - 1] = symbols[symbols.size - 1] + "</w>"
        }
        return symbols
    }

    private fun bpe(initial: List<String>): IntArray {
        var symbols = initial
        while (symbols.size > 1) {
            var bestRank = Int.MAX_VALUE
            var bestLeft = ""
            var bestRight = ""
            for (i in 0 until symbols.size - 1) {
                val left = symbols[i]
                val right = symbols[i + 1]
                val rank = mergeRanks[pairKey(left, right)] ?: continue
                if (rank < bestRank) {
                    bestRank = rank
                    bestLeft = left
                    bestRight = right
                }
            }
            if (bestRank == Int.MAX_VALUE) break
            val merged = ArrayList<String>(symbols.size)
            var i = 0
            while (i < symbols.size) {
                if (i < symbols.size - 1 && symbols[i] == bestLeft && symbols[i + 1] == bestRight) {
                    merged.add(bestLeft + bestRight)
                    i += 2
                } else {
                    merged.add(symbols[i])
                    i += 1
                }
            }
            symbols = merged
        }
        return IntArray(symbols.size) { idx -> vocab[symbols[idx]] ?: eosId }
    }

    companion object {
        const val DEFAULT_CONTEXT_LENGTH = 77
        const val DEFAULT_PAD_ID = 0

        /**
         * 连续空白：ASCII `\s` + Unicode White_Space（NEL/NBSP/EN QUAD…/IDEOGRAPHIC SPACE）。
         * Python `tokenizers` 的 Rust 正则 `\s+` 为 Unicode 语义，这里显式列出保证一致。
         */
        private val WHITESPACE_REGEX = Regex(
            "[\\s\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+"
        )

        /** CLIP 预切分正则（与 tokenizer.json 中 Split 预分词器一致）。 */
        private val PRETOKEN_REGEX = Regex(
            "'s|'t|'re|'ve|'m|'ll|'d|[\\p{L}]+|[\\p{N}]|[^\\s\\p{L}\\p{N}]+"
        )

        private fun pairKey(left: String, right: String): String = left + "\u0000" + right

        /** GPT-2 byte-level unicode 映射（与 tokenizers ByteLevel 预分词器完全一致）。 */
        private fun buildByteEncoder(): Array<String> {
            val direct = ArrayList<Int>(256)
            for (b in 33..126) direct.add(b)
            for (b in 161..172) direct.add(b)
            for (b in 174..255) direct.add(b)
            val mapped = HashMap<Int, Int>()
            for ((i, b) in direct.withIndex()) mapped[b] = b
            var next = 256
            for (b in 0..255) {
                if (!mapped.containsKey(b)) {
                    mapped[b] = next
                    next++
                }
            }
            return Array(256) { b -> mapped.getValue(b).toChar().toString() }
        }

        fun fromTokenizerJson(jsonBytes: ByteArray): MobileClipBpeTokenizer =
            fromTokenizerJson(String(jsonBytes, Charsets.UTF_8))

        fun fromTokenizerJson(json: String): MobileClipBpeTokenizer {
            val root = JSONObject(json)
            val model = root.optJSONObject("model") ?: throw IllegalArgumentException("tokenizer.json 缺少 model 字段")
            val type = model.optString("type", "")
            if (type != "BPE") throw IllegalArgumentException("仅支持 BPE 分词器，实际为 $type")
            val vocabObj = model.optJSONObject("vocab") ?: throw IllegalArgumentException("tokenizer.json 缺少 model.vocab")
            if (vocabObj.length() == 0) throw IllegalArgumentException("tokenizer.json 词表为空")
            val vocab = HashMap<String, Int>(vocabObj.length() * 2)
            val keys = vocabObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                vocab[k] = vocabObj.getInt(k)
            }
            val mergesArr: JSONArray = model.optJSONArray("merges")
                ?: throw IllegalArgumentException("tokenizer.json 缺少 model.merges")
            val mergeRanks = HashMap<String, Int>(mergesArr.length() * 2)
            for (i in 0 until mergesArr.length()) {
                val entry = mergesArr.get(i)
                val pair: Pair<String, String> = when (entry) {
                    is String -> {
                        val parts = entry.split(' ')
                        if (parts.size != 2) throw IllegalArgumentException("非法 merge 条目：$entry")
                        parts[0] to parts[1]
                    }
                    is JSONArray -> {
                        if (entry.length() != 2) throw IllegalArgumentException("非法 merge 条目：$entry")
                        entry.getString(0) to entry.getString(1)
                    }
                    else -> throw IllegalArgumentException("非法 merge 条目类型：${entry?.javaClass?.simpleName}")
                }
                val key = pairKey(pair.first, pair.second)
                if (!mergeRanks.containsKey(key)) mergeRanks[key] = i
            }
            if (mergeRanks.isEmpty()) throw IllegalArgumentException("tokenizer.json merges 为空")
            val bos = vocab["<|startoftext|>"] ?: throw IllegalArgumentException("词表缺少 <|startoftext|>")
            val eos = vocab["<|endoftext|>"] ?: throw IllegalArgumentException("词表缺少 <|endoftext|>")
            return MobileClipBpeTokenizer(vocab, mergeRanks, bos, eos, DEFAULT_PAD_ID, DEFAULT_CONTEXT_LENGTH)
        }
    }
}
