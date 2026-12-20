package com.cuelens.app.edge.onnx

/**
 * 纯 Kotlin 的 ONNX（protobuf）最小解析器：只解析推理所需的 ModelProto / GraphProto / NodeProto /
 * TensorProto / AttributeProto / ValueInfoProto / OperatorSetIdProto 字段。
 *
 * 设计目标：在不新增任何第三方运行时依赖（工程需 `--offline` 构建）的前提下，端侧加载并执行
 * 自研轻量 CNN 导出的 INT8 QDQ ONNX 模型；遇到任何不支持的结构（子图、external data、double 张量等）
 * 立即抛出 [OnnxMiniException]，由上层可插拔后端捕获并回退到现有 EdgeINT8-MLP / 启发式。
 */
class OnnxMiniException(message: String, cause: Throwable? = null) : Exception(message, cause)

enum class OnnxDtype(val code: Int, val minInt: Int, val maxInt: Int) {
    FLOAT(1, 0, 0),
    UINT8(2, 0, 255),
    INT8(3, -128, 127),
    INT32(6, Int.MIN_VALUE, Int.MAX_VALUE),
    INT64(7, 0, 0);

    companion object {
        fun fromCode(code: Int): OnnxDtype =
            entries.firstOrNull { it.code == code } ?: throw OnnxMiniException("不支持的张量数据类型 code=$code")
    }
}

/** 运行期张量：按 dtype 只填 floats / ints / longs 之一。 */
class OnnxTensor(
    val dtype: OnnxDtype,
    val dims: IntArray,
    val floats: FloatArray? = null,
    val ints: IntArray? = null,
    val longs: LongArray? = null,
    val name: String = ""
) {
    val numel: Int
        get() {
            var n = 1
            for (d in dims) n *= d
            return n
        }

    fun dimsString(): String = dims.joinToString("x")
}

class OnnxAttribute(
    val name: String,
    val f: Float? = null,
    val i: Long? = null,
    val floats: FloatArray? = null,
    val ints: LongArray? = null,
    val s: ByteArray? = null
)

class OnnxNode(
    val name: String,
    val opType: String,
    val domain: String,
    val inputs: List<String>,
    val outputs: List<String>,
    val attributes: Map<String, OnnxAttribute>
)

class OnnxGraph(
    val name: String,
    val nodes: List<OnnxNode>,
    val initializers: Map<String, OnnxTensor>,
    val inputs: List<Pair<String, IntArray>>,
    val outputs: List<Pair<String, IntArray>>
)

class OnnxModel(
    val irVersion: Long,
    val opsetVersion: Long,
    val producerName: String,
    val producerVersion: String,
    val docString: String,
    val graph: OnnxGraph
)

/** protobuf 线格式读取器（仅支持 varint / fixed64 / length-delimited / fixed32）。 */
internal class ProtoReader(private val buf: ByteArray, private var pos: Int, private val limit: Int) {
    constructor(buf: ByteArray) : this(buf, 0, buf.size)

    fun eof(): Boolean = pos >= limit

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= limit) throw OnnxMiniException("ONNX 解析失败：varint 截断")
            val b = buf[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw OnnxMiniException("ONNX 解析失败：varint 过长")
        }
    }

    fun readTag(): Int {
        val t = readVarint()
        if (t < 0 || t > Int.MAX_VALUE) throw OnnxMiniException("ONNX 解析失败：非法 tag")
        return t.toInt()
    }

    fun readFixed32(): Int {
        if (pos + 4 > limit) throw OnnxMiniException("ONNX 解析失败：fixed32 截断")
        val v = (buf[pos].toInt() and 0xFF) or
            ((buf[pos + 1].toInt() and 0xFF) shl 8) or
            ((buf[pos + 2].toInt() and 0xFF) shl 16) or
            ((buf[pos + 3].toInt() and 0xFF) shl 24)
        pos += 4
        return v
    }

    fun readFloat(): Float = Float.fromBits(readFixed32())

    fun readBytes(): ByteArray {
        val len = readVarint().toInt()
        if (len < 0 || pos + len > limit) throw OnnxMiniException("ONNX 解析失败：length-delimited 截断")
        val out = buf.copyOfRange(pos, pos + len)
        pos += len
        return out
    }

    fun readString(): String = String(readBytes(), Charsets.UTF_8)

    fun subReader(): ProtoReader {
        val len = readVarint().toInt()
        if (len < 0 || pos + len > limit) throw OnnxMiniException("ONNX 解析失败：子消息截断")
        val r = ProtoReader(buf, pos, pos + len)
        pos += len
        return r
    }

    fun skip(wire: Int) {
        when (wire) {
            0 -> readVarint()
            1 -> {
                if (pos + 8 > limit) throw OnnxMiniException("ONNX 解析失败：fixed64 截断")
                pos += 8
            }
            2 -> {
                val len = readVarint().toInt()
                if (len < 0 || pos + len > limit) throw OnnxMiniException("ONNX 解析失败：跳过字段截断")
                pos += len
            }
            5 -> readFixed32()
            else -> throw OnnxMiniException("ONNX 解析失败：不支持的 wire type=$wire")
        }
    }
}

object OnnxProtoParser {

    fun parse(bytes: ByteArray): OnnxModel {
        if (bytes.isEmpty()) throw OnnxMiniException("ONNX 数据为空")
        var irVersion = 0L
        var producerName = ""
        var producerVersion = ""
        var docString = ""
        var graph: OnnxGraph? = null
        var opset: Long? = null
        val r = ProtoReader(bytes)
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> irVersion = r.readVarint()
                2 -> producerName = r.readString()
                3 -> producerVersion = r.readString()
                4 -> r.skip(wire) // domain
                5 -> r.skip(wire) // model_version
                6 -> docString = r.readString()
                7 -> graph = parseGraph(r.subReader())
                8 -> {
                    val v = parseOpset(r.subReader())
                    if (v.first.isEmpty() || v.first == "ai.onnx") opset = v.second
                }
                else -> r.skip(wire)
            }
        }
        val g = graph ?: throw OnnxMiniException("ONNX 缺少 graph")
        val opv = opset ?: throw OnnxMiniException("ONNX 缺少默认域 opset_import")
        return OnnxModel(irVersion, opv, producerName, producerVersion, docString, g)
    }

    /** 返回 (domain, version)。 */
    private fun parseOpset(r: ProtoReader): Pair<String, Long> {
        var domain = ""
        var version = 0L
        while (!r.eof()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                1 -> domain = r.readString()
                2 -> version = r.readVarint()
                else -> r.skip(tag and 7)
            }
        }
        return domain to version
    }

    private fun parseGraph(r: ProtoReader): OnnxGraph {
        var name = ""
        val nodes = ArrayList<OnnxNode>()
        val initializers = LinkedHashMap<String, OnnxTensor>()
        val inputs = ArrayList<Pair<String, IntArray>>()
        val outputs = ArrayList<Pair<String, IntArray>>()
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> nodes.add(parseNode(r.subReader()))
                2 -> name = r.readString()
                5 -> {
                    val t = parseTensor(r.subReader())
                    if (t.name.isEmpty()) throw OnnxMiniException("ONNX initializer 缺少名称")
                    initializers[t.name] = t
                }
                11 -> inputs.add(parseValueInfo(r.subReader()))
                12 -> outputs.add(parseValueInfo(r.subReader()))
                else -> r.skip(wire)
            }
        }
        return OnnxGraph(name, nodes, initializers, inputs, outputs)
    }

    private fun parseValueInfo(r: ProtoReader): Pair<String, IntArray> {
        var name = ""
        var dims: IntArray? = null
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> name = r.readString()
                2 -> dims = parseTypeProto(r.subReader())
                else -> r.skip(wire)
            }
        }
        if (name.isEmpty()) throw OnnxMiniException("ONNX ValueInfo 缺少名称")
        // 未声明形状或含符号维度时用 -1 表示动态
        return name to (dims ?: intArrayOf(-1))
    }

    private fun parseTypeProto(r: ProtoReader): IntArray? {
        var dims: IntArray? = null
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> dims = parseTensorType(r.subReader())
                else -> r.skip(wire)
            }
        }
        return dims
    }

    private fun parseTensorType(r: ProtoReader): IntArray? {
        var dims: IntArray? = null
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> r.skip(wire) // elem_type（输入输出均为 FLOAT 会在运行期校验）
                2 -> dims = parseShape(r.subReader())
                else -> r.skip(wire)
            }
        }
        return dims
    }

    private fun parseShape(r: ProtoReader): IntArray {
        val dims = ArrayList<Int>()
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            if (field == 1) {
                dims.add(parseDim(r.subReader()))
            } else {
                r.skip(wire)
            }
        }
        return dims.toIntArray()
    }

    private fun parseDim(r: ProtoReader): Int {
        var v = -1
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> v = r.readVarint().toInt()
                2 -> {
                    r.skip(wire) // dim_param：符号维度
                    v = -1
                }
                else -> r.skip(wire)
            }
        }
        return v
    }

    private fun parseNode(r: ProtoReader): OnnxNode {
        var name = ""
        var opType = ""
        var domain = ""
        val inputs = ArrayList<String>()
        val outputs = ArrayList<String>()
        val attrs = LinkedHashMap<String, OnnxAttribute>()
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> inputs.add(r.readString())
                2 -> outputs.add(r.readString())
                3 -> name = r.readString()
                4 -> opType = r.readString()
                5 -> {
                    val a = parseAttribute(r.subReader())
                    attrs[a.name] = a
                }
                7 -> domain = r.readString()
                else -> r.skip(wire)
            }
        }
        if (opType.isEmpty()) throw OnnxMiniException("ONNX 节点缺少 op_type")
        return OnnxNode(name, opType, domain, inputs, outputs, attrs)
    }

    private fun parseAttribute(r: ProtoReader): OnnxAttribute {
        var name = ""
        var f: Float? = null
        var i: Long? = null
        var s: ByteArray? = null
        var floats: FloatArray? = null
        var ints: LongArray? = null
        val fl = ArrayList<Float>()
        val il = ArrayList<Long>()
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> name = r.readString()
                2 -> f = r.readFloat()
                3 -> i = r.readVarint()
                4 -> s = r.readBytes()
                5, 6, 10, 11, 22 -> throw OnnxMiniException("ONNX 属性 $name 含张量/图/稀疏张量，端侧最小运行时不支持")
                7 -> {
                    if (wire == 2) {
                        val sub = r.subReader()
                        while (!sub.eof()) fl.add(sub.readFloat())
                    } else {
                        fl.add(r.readFloat())
                    }
                }
                8 -> {
                    if (wire == 2) {
                        val sub = r.subReader()
                        while (!sub.eof()) il.add(sub.readVarint())
                    } else {
                        il.add(r.readVarint())
                    }
                }
                20 -> r.skip(wire) // type
                else -> r.skip(wire)
            }
        }
        if (fl.isNotEmpty()) floats = fl.toFloatArray()
        if (il.isNotEmpty()) ints = il.toLongArray()
        return OnnxAttribute(name, f, i, floats, ints, s)
    }

    private fun parseTensor(r: ProtoReader): OnnxTensor {
        val dims = ArrayList<Int>()
        var dataType = 0
        var name = ""
        var raw: ByteArray? = null
        val floatData = ArrayList<Float>()
        val int32Data = ArrayList<Int>()
        val int64Data = ArrayList<Long>()
        while (!r.eof()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when (field) {
                1 -> if (wire == 2) {
                    val sub = r.subReader()
                    while (!sub.eof()) dims.add(sub.readVarint().toInt())
                } else {
                    dims.add(r.readVarint().toInt())
                }
                2 -> dataType = r.readVarint().toInt()
                4 -> if (wire == 2) {
                    val sub = r.subReader()
                    while (!sub.eof()) floatData.add(sub.readFloat())
                } else {
                    floatData.add(r.readFloat())
                }
                5 -> if (wire == 2) {
                    val sub = r.subReader()
                    while (!sub.eof()) int32Data.add(sub.readVarint().toInt())
                } else {
                    int32Data.add(r.readVarint().toInt())
                }
                7 -> if (wire == 2) {
                    val sub = r.subReader()
                    while (!sub.eof()) int64Data.add(sub.readVarint())
                } else {
                    int64Data.add(r.readVarint())
                }
                8 -> name = r.readString()
                9 -> raw = r.readBytes()
                10 -> throw OnnxMiniException("ONNX double 张量不受支持")
                13, 14 -> throw OnnxMiniException("ONNX external_data 张量不受支持")
                else -> r.skip(wire)
            }
        }
        val dtype = OnnxDtype.fromCode(dataType)
        val dimsArr = dims.toIntArray()
        var numel = 1
        for (d in dimsArr) {
            if (d < 0) throw OnnxMiniException("ONNX 张量 $name 含非法维度")
            numel *= d
        }
        return when (dtype) {
            OnnxDtype.FLOAT -> {
                val arr = FloatArray(numel)
                if (raw != null) {
                    if (raw.size != numel * 4) throw OnnxMiniException("ONNX 张量 $name raw_data 长度不符")
                    val bb = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    bb.asFloatBuffer().get(arr)
                } else {
                    if (floatData.size != numel) throw OnnxMiniException("ONNX 张量 $name float_data 数量不符")
                    for (k in 0 until numel) arr[k] = floatData[k]
                }
                OnnxTensor(dtype, dimsArr, floats = arr, ints = null, longs = null, name = name)
            }
            OnnxDtype.INT8, OnnxDtype.UINT8, OnnxDtype.INT32 -> {
                val arr = IntArray(numel)
                if (raw != null) {
                    when (dtype) {
                        OnnxDtype.INT8 -> {
                            if (raw.size != numel) throw OnnxMiniException("ONNX 张量 $name raw_data 长度不符")
                            for (k in 0 until numel) arr[k] = raw[k].toInt()
                        }
                        OnnxDtype.UINT8 -> {
                            if (raw.size != numel) throw OnnxMiniException("ONNX 张量 $name raw_data 长度不符")
                            for (k in 0 until numel) arr[k] = raw[k].toInt() and 0xFF
                        }
                        else -> {
                            if (raw.size != numel * 4) throw OnnxMiniException("ONNX 张量 $name raw_data 长度不符")
                            val bb = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            bb.asIntBuffer().get(arr)
                        }
                    }
                } else {
                    if (int32Data.size != numel) throw OnnxMiniException("ONNX 张量 $name int32_data 数量不符")
                    for (k in 0 until numel) arr[k] = int32Data[k]
                }
                OnnxTensor(dtype, dimsArr, floats = null, ints = arr, longs = null, name = name)
            }
            OnnxDtype.INT64 -> {
                val arr = LongArray(numel)
                if (raw != null) {
                    if (raw.size != numel * 8) throw OnnxMiniException("ONNX 张量 $name raw_data 长度不符")
                    val bb = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    bb.asLongBuffer().get(arr)
                } else {
                    if (int64Data.size != numel) throw OnnxMiniException("ONNX 张量 $name int64_data 数量不符")
                    for (k in 0 until numel) arr[k] = int64Data[k]
                }
                OnnxTensor(dtype, dimsArr, floats = null, ints = null, longs = arr, name = name)
            }
        }
    }
}
