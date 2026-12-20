package com.cuelens.app.receipt

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Locale

/**
 * 回执 JSON 的确定性序列化与规范形式（纯 Kotlin / org.json，JVM 与 Android 行为一致）。
 *
 * - [canonical]：键名按 UTF-16 码元自然序升序、无任何多余空白、非 ASCII 字符原样输出（UTF-8 编码），
 *   用于计算内容摘要哈希；相同内容在任何平台/时区得到同一字节序列；
 * - [pretty]：保持字段插入顺序、2 空格缩进，便于人阅读与打印；
 * - JSON 字符串转义由本类自行实现（不依赖 Android/JVM 各自不同的 `JSONObject.quote` 细节）。
 */
object CreationReceiptCanonicalJson {

    fun canonical(value: Any?): String = write(value, pretty = false, sortKeys = true, depth = 0)

    fun pretty(value: Any?): String = write(value, pretty = true, sortKeys = false, depth = 0)

    private fun write(value: Any?, pretty: Boolean, sortKeys: Boolean, depth: Int): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> writeObject(value, pretty, sortKeys, depth)
        is JSONArray -> writeArray(value, pretty, sortKeys, depth)
        is String -> quote(value)
        is Boolean -> if (value) "true" else "false"
        is Number -> numberToString(value)
        else -> quote(value.toString())
    }

    private fun writeObject(obj: JSONObject, pretty: Boolean, sortKeys: Boolean, depth: Int): String {
        val keys = ArrayList<String>()
        val iterator = obj.keys()
        while (iterator.hasNext()) keys.add(iterator.next())
        if (sortKeys) keys.sort()
        if (keys.isEmpty()) return "{}"
        if (!pretty) {
            return keys.joinToString(separator = ",", prefix = "{", postfix = "}") { key ->
                quote(key) + ":" + write(obj.opt(key), pretty = false, sortKeys = true, depth = depth + 1)
            }
        }
        val indent = "  ".repeat(depth + 1)
        val closingIndent = "  ".repeat(depth)
        return keys.joinToString(separator = ",\n", prefix = "{\n", postfix = "\n$closingIndent}") { key ->
            indent + quote(key) + ": " + write(obj.opt(key), pretty = true, sortKeys = false, depth = depth + 1)
        }
    }

    private fun writeArray(arr: JSONArray, pretty: Boolean, sortKeys: Boolean, depth: Int): String {
        if (arr.length() == 0) return "[]"
        if (!pretty) {
            return (0 until arr.length()).joinToString(separator = ",", prefix = "[", postfix = "]") { index ->
                write(arr.opt(index), pretty = false, sortKeys = true, depth = depth + 1)
            }
        }
        val indent = "  ".repeat(depth + 1)
        val closingIndent = "  ".repeat(depth)
        return (0 until arr.length()).joinToString(separator = ",\n", prefix = "[\n", postfix = "\n$closingIndent]") { index ->
            indent + write(arr.opt(index), pretty = true, sortKeys = false, depth = depth + 1)
        }
    }

    /** RFC 8259 字符串转义：仅转义引号、反斜杠、控制字符与常见空白；非 ASCII 原样输出。 */
    fun quote(raw: String): String = buildString(raw.length + 2) {
        append('"')
        for (ch in raw) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') {
                    append(String.format(Locale.US, "\\u%04x", ch.code))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private fun numberToString(number: Number): String = when (number) {
        is Int, is Long, is Short, is Byte, is BigInteger -> number.toString()
        is BigDecimal -> number.toPlainString()
        is Double -> if (number.isFinite()) number.toString() else "null"
        is Float -> if (number.isFinite()) number.toString() else "null"
        else -> number.toString()
    }
}
