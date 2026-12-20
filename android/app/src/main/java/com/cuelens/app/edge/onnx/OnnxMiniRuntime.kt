package com.cuelens.app.edge.onnx

import kotlin.math.exp
import kotlin.math.round

/** 加载后对外暴露的模型元信息（用于诚实标注模型来源/版本与端侧自检）。 */
class OnnxModelInfo(
    val irVersion: Long,
    val opsetVersion: Long,
    val producer: String,
    val inputName: String,
    val inputShape: IntArray,
    val outputNames: List<String>,
    val outputShapes: Map<String, IntArray>,
    val opTypes: List<String>,
    val initializerCount: Int,
    val int8InitializerCount: Int,
    val quantizeLinearCount: Int
)

/**
 * 纯 Kotlin 的 ONNX 最小推理运行时（仅覆盖 CueLens 自研景别/美学 CNN 导出并静态 INT8 QDQ 量化后的算子子集）：
 *
 * 支持算子白名单：Conv（group=1、显式 pads）、Relu、GlobalAveragePool、Flatten、Reshape、Gemm、
 * Sigmoid、Softmax、QuantizeLinear、DequantizeLinear。QDQ 语义按 ONNX 规范执行：
 * QuantizeLinear 以「除 scale → 四舍六入五成双（rint）→ 加 zero_point → 截断到 INT8/UINT8」量化，
 * DequantizeLinear 以「(q - zero_point) * scale」反量化（支持逐张量与逐通道 axis）。
 *
 * 安全边界：加载时即完成算子白名单、opset（13..18）、单浮点输入、静态形状、属性白名单与一次零输入演练；
 * 任何不满足项抛出 [OnnxMiniException]，由上层可插拔后端捕获并回退到现有 EdgeINT8-MLP / 启发式。
 */
class OnnxMiniRuntime private constructor(
    val info: OnnxModelInfo,
    private val ops: List<CompiledOp>,
    private val initializers: Map<String, OnnxTensor>,
    private val inputNumel: Int,
    private val outputNames: List<String>
) {

    /** 执行单输入前向推理，返回输出名 → float 数组（与 ONNX 图输出一一对应）。 */
    fun run(input: FloatArray): Map<String, FloatArray> = executeGraph(input, null)

    private fun executeGraph(input: FloatArray, shapesOut: MutableMap<String, IntArray>?): Map<String, FloatArray> {
        if (input.size != inputNumel) {
            throw OnnxMiniException("输入元素数量不符：期望 $inputNumel，实际 ${input.size}")
        }
        val env = HashMap<String, OnnxTensor>(initializers.size + ops.size * 2 + 4)
        env.putAll(initializers)
        env[info.inputName] = OnnxTensor(OnnxDtype.FLOAT, info.inputShape, floats = input)
        for (op in ops) op.execute(env)
        val out = LinkedHashMap<String, FloatArray>()
        for (name in outputNames) {
            val t = env[name] ?: throw OnnxMiniException("输出 $name 未被计算")
            if (t.dtype != OnnxDtype.FLOAT || t.floats == null) throw OnnxMiniException("输出 $name 不是 FLOAT")
            shapesOut?.put(name, t.dims.copyOf())
            out[name] = t.floats
        }
        return out
    }

    companion object {
        val SUPPORTED_OPS: Set<String> = linkedSetOf(
            "Conv", "Relu", "GlobalAveragePool", "Flatten", "Reshape", "Gemm", "Sigmoid", "Softmax",
            "QuantizeLinear", "DequantizeLinear"
        )
        private val SUPPORTED_DOMAINS = setOf("", "ai.onnx")
        private const val MIN_OPSET = 13L
        private const val MAX_OPSET = 18L

        fun load(bytes: ByteArray): OnnxMiniRuntime {
            val model = OnnxProtoParser.parse(bytes)
            if (model.opsetVersion < MIN_OPSET || model.opsetVersion > MAX_OPSET) {
                throw OnnxMiniException("仅支持 ai.onnx opset $MIN_OPSET..$MAX_OPSET，模型为 ${model.opsetVersion}")
            }
            val graph = model.graph
            val initializers = LinkedHashMap<String, OnnxTensor>()
            for ((name, t) in graph.initializers) {
                if (initializers.put(name, t) != null) throw OnnxMiniException("initializer 重名：$name")
            }
            val graphInputs = graph.inputs.filter { !initializers.containsKey(it.first) }
            if (graphInputs.size != 1) throw OnnxMiniException("仅支持单输入模型，实际 ${graphInputs.size} 个输入")
            val inputName = graphInputs[0].first
            val inputShape = graphInputs[0].second
            if (inputShape.isEmpty() || inputShape.any { it <= 0 }) {
                throw OnnxMiniException("输入形状必须静态且为正：${inputShape.joinToString("x")}")
            }
            var inputNumel = 1
            for (d in inputShape) inputNumel *= d

            val available = LinkedHashSet<String>()
            available.add(inputName)
            available.addAll(initializers.keys)
            val ops = ArrayList<CompiledOp>()
            for (node in graph.nodes) {
                if (node.domain !in SUPPORTED_DOMAINS) throw OnnxMiniException("不支持的算子域：${node.domain}")
                if (node.opType !in SUPPORTED_OPS) {
                    throw OnnxMiniException("不支持的算子 ${node.opType}（支持：${SUPPORTED_OPS.joinToString(",")}）")
                }
                for (inp in node.inputs) {
                    if (inp.isNotEmpty() && inp !in available) throw OnnxMiniException("节点 ${node.opType} 引用了未定义的输入 $inp")
                }
                if (node.outputs.isEmpty()) throw OnnxMiniException("节点 ${node.opType} 无输出")
                val compiled = compileNode(node)
                for (outName in node.outputs) {
                    if (outName.isEmpty()) throw OnnxMiniException("节点 ${node.opType} 输出名为空")
                    if (!available.add(outName)) throw OnnxMiniException("张量 $outName 被重复定义")
                }
                ops.add(compiled)
            }
            val outputNames = graph.outputs.map { it.first }
            for (o in outputNames) {
                if (o !in available) throw OnnxMiniException("图输出 $o 未被任何节点或 initializer 定义")
            }
            val declaredDims = graph.outputs.associate { it.first to it.second }
            val int8Init = initializers.values.count { it.dtype == OnnxDtype.INT8 || it.dtype == OnnxDtype.UINT8 }
            val qCount = graph.nodes.count { it.opType == "QuantizeLinear" }
            val info = OnnxModelInfo(
                irVersion = model.irVersion,
                opsetVersion = model.opsetVersion,
                producer = listOf(model.producerName, model.producerVersion).filter { it.isNotBlank() }.joinToString(" "),
                inputName = inputName,
                inputShape = inputShape,
                outputNames = outputNames,
                outputShapes = emptyMap(),
                opTypes = graph.nodes.map { it.opType },
                initializerCount = initializers.size,
                int8InitializerCount = int8Init,
                quantizeLinearCount = qCount
            )
            val runtime = OnnxMiniRuntime(info, ops, initializers, inputNumel, outputNames)
            // 加载即演练一次：校验算子实现、输出类型与形状（声明的动态维度 -1 仅校验已知维）
            val shapes = LinkedHashMap<String, IntArray>()
            runtime.executeGraph(FloatArray(inputNumel), shapes)
            for (name in outputNames) {
                val got = shapes[name] ?: throw OnnxMiniException("输出 $name 缺失")
                val declared = declaredDims[name] ?: intArrayOf(-1)
                if (declared.size == got.size) {
                    for (i in declared.indices) {
                        if (declared[i] > 0 && declared[i] != got[i]) {
                            throw OnnxMiniException("输出 $name 形状不符：声明 ${declared.joinToString("x")}，实际 ${got.joinToString("x")}")
                        }
                    }
                } else if (declared.size == 1 && declared[0] < 0) {
                    // 声明为未知形状：接受
                } else {
                    throw OnnxMiniException("输出 $name 形状维数不符：声明 ${declared.joinToString("x")}，实际 ${got.joinToString("x")}")
                }
            }
            val finalInfo = OnnxModelInfo(
                irVersion = info.irVersion, opsetVersion = info.opsetVersion, producer = info.producer,
                inputName = info.inputName, inputShape = info.inputShape, outputNames = info.outputNames,
                outputShapes = shapes, opTypes = info.opTypes, initializerCount = info.initializerCount,
                int8InitializerCount = info.int8InitializerCount, quantizeLinearCount = info.quantizeLinearCount
            )
            return OnnxMiniRuntime(finalInfo, ops, initializers, inputNumel, outputNames)
        }

        private fun compileNode(node: OnnxNode): CompiledOp {
            val ins = node.inputs
            val outs = node.outputs
            return when (node.opType) {
                "QuantizeLinear" -> {
                    checkAttrs(node, setOf("axis"))
                    requireInputs(node, 2, 3)
                    QuantizeLinearOp(ins[0], ins[1], ins.getOrNull(2)?.takeIf { it.isNotEmpty() }, outs[0], node.intAttr("axis", 1).toInt())
                }
                "DequantizeLinear" -> {
                    checkAttrs(node, setOf("axis"))
                    requireInputs(node, 2, 3)
                    DequantizeLinearOp(ins[0], ins[1], ins.getOrNull(2)?.takeIf { it.isNotEmpty() }, outs[0], node.intAttr("axis", 1).toInt())
                }
                "Conv" -> {
                    checkAttrs(node, setOf("auto_pad", "dilations", "group", "kernel_shape", "pads", "strides"))
                    requireInputs(node, 2, 3)
                    val autoPad = node.stringAttr("auto_pad", "NOTSET")
                    if (autoPad != "NOTSET") throw OnnxMiniException("Conv 仅支持 auto_pad=NOTSET，实际 $autoPad")
                    val group = node.intAttr("group", 1).toInt()
                    if (group != 1) throw OnnxMiniException("Conv 仅支持 group=1，实际 $group")
                    val dilations = node.intsAttr("dilations", longArrayOf(1, 1))
                    if (dilations.size != 2 || dilations[0] != 1L || dilations[1] != 1L) throw OnnxMiniException("Conv 仅支持 dilations=[1,1]")
                    val strides = node.intsAttr("strides", longArrayOf(1, 1))
                    if (strides.size != 2 || strides.any { it <= 0 }) throw OnnxMiniException("Conv strides 非法")
                    val pads = node.intsAttr("pads", longArrayOf(0, 0, 0, 0))
                    if (pads.size != 4 || pads.any { it < 0 }) throw OnnxMiniException("Conv pads 非法（需 4 个非负整数）")
                    val kernelShape = node.attributes["kernel_shape"]?.let { a -> a.ints ?: throw OnnxMiniException("Conv kernel_shape 类型不符") }
                    ConvOp(
                        ins[0], ins[1], ins.getOrNull(2)?.takeIf { it.isNotEmpty() }, outs[0],
                        intArrayOf(strides[0].toInt(), strides[1].toInt()),
                        intArrayOf(pads[0].toInt(), pads[1].toInt(), pads[2].toInt(), pads[3].toInt()),
                        kernelShape?.let { intArrayOf(it[0].toInt(), it[1].toInt()) }
                    )
                }
                "Relu" -> {
                    checkAttrs(node, emptySet())
                    requireInputs(node, 1, 1)
                    ReluOp(ins[0], outs[0])
                }
                "GlobalAveragePool" -> {
                    checkAttrs(node, emptySet())
                    requireInputs(node, 1, 1)
                    GlobalAveragePoolOp(ins[0], outs[0])
                }
                "Flatten" -> {
                    checkAttrs(node, setOf("axis"))
                    requireInputs(node, 1, 1)
                    FlattenOp(ins[0], outs[0], node.intAttr("axis", 1).toInt())
                }
                "Reshape" -> {
                    checkAttrs(node, setOf("allowzero"))
                    requireInputs(node, 2, 2)
                    ReshapeOp(ins[0], ins[1], outs[0], node.intAttr("allowzero", 0).toInt())
                }
                "Gemm" -> {
                    checkAttrs(node, setOf("alpha", "beta", "transA", "transB"))
                    requireInputs(node, 2, 3)
                    GemmOp(
                        ins[0], ins[1], ins.getOrNull(2)?.takeIf { it.isNotEmpty() }, outs[0],
                        node.floatAttr("alpha", 1f), node.floatAttr("beta", 1f),
                        node.intAttr("transA", 0).toInt(), node.intAttr("transB", 0).toInt()
                    )
                }
                "Sigmoid" -> {
                    checkAttrs(node, emptySet())
                    requireInputs(node, 1, 1)
                    SigmoidOp(ins[0], outs[0])
                }
                "Softmax" -> {
                    checkAttrs(node, setOf("axis"))
                    requireInputs(node, 1, 1)
                    SoftmaxOp(ins[0], outs[0], node.intAttr("axis", -1).toInt())
                }
                else -> throw OnnxMiniException("未实现的算子 ${node.opType}")
            }
        }

        private fun requireInputs(node: OnnxNode, min: Int, max: Int) {
            if (node.inputs.size < min || node.inputs.size > max) {
                throw OnnxMiniException("节点 ${node.opType} 输入数量 ${node.inputs.size} 不在 $min..$max")
            }
            for (i in 0 until min) {
                if (node.inputs[i].isEmpty()) throw OnnxMiniException("节点 ${node.opType} 缺少必需输入 #$i")
            }
        }

        private fun checkAttrs(node: OnnxNode, allowed: Set<String>) {
            for (k in node.attributes.keys) {
                if (k !in allowed) throw OnnxMiniException("节点 ${node.opType} 含未支持属性 $k")
            }
        }
    }

}

// ---------------------------------------------------------------------------
// 节点编译结果
// ---------------------------------------------------------------------------
private interface CompiledOp {
    fun execute(env: MutableMap<String, OnnxTensor>)
}

private fun OnnxNode.intAttr(name: String, default: Long): Long {
    val a = attributes[name] ?: return default
    return a.i ?: throw OnnxMiniException("$opType.$name 应为整数")
}

private fun OnnxNode.floatAttr(name: String, default: Float): Float {
    val a = attributes[name] ?: return default
    return a.f ?: throw OnnxMiniException("$opType.$name 应为浮点数")
}

private fun OnnxNode.intsAttr(name: String, default: LongArray): LongArray {
    val a = attributes[name] ?: return default
    return a.ints ?: throw OnnxMiniException("$opType.$name 应为整数数组")
}

private fun OnnxNode.stringAttr(name: String, default: String): String {
    val a = attributes[name] ?: return default
    val bytes = a.s ?: throw OnnxMiniException("$opType.$name 应为字符串")
    return String(bytes, Charsets.UTF_8)
}

private fun requireTensor(env: Map<String, OnnxTensor>, name: String): OnnxTensor =
    env[name] ?: throw OnnxMiniException("缺少张量 $name")

private fun requireFloat(t: OnnxTensor, what: String): FloatArray =
    t.floats ?: throw OnnxMiniException("$what 需为 FLOAT 张量")

private fun product(dims: IntArray, from: Int, until: Int): Int {
    var p = 1
    for (i in from until until) p *= dims[i]
    return p
}

private fun normalizeAxis(axis: Int, rank: Int): Int {
    val a = if (axis < 0) axis + rank else axis
    if (a < 0 || a >= rank) throw OnnxMiniException("axis=$axis 超出秩 $rank")
    return a
}

private fun clampInt(v: Int, lo: Int, hi: Int): Int = if (v < lo) lo else if (v > hi) hi else v

// ---------------------------------------------------------------------------
// QuantizeLinear / DequantizeLinear
// ---------------------------------------------------------------------------
private class QuantizeLinearOp(
    private val xName: String, private val scaleName: String, private val zpName: String?, private val outName: String,
    private val axisAttr: Int
) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val x = requireTensor(env, xName)
        val xf = requireFloat(x, "QuantizeLinear.x")
        val scale = requireFloat(requireTensor(env, scaleName), "QuantizeLinear.y_scale")
        val zpT = zpName?.let { requireTensor(env, it) }
        val outDtype = zpT?.dtype ?: OnnxDtype.UINT8
        if (outDtype != OnnxDtype.INT8 && outDtype != OnnxDtype.UINT8) throw OnnxMiniException("QuantizeLinear 仅支持 INT8/UINT8 输出")
        val zp = zpT?.ints
        val qmin = outDtype.minInt
        val qmax = outDtype.maxInt
        val out = IntArray(xf.size)
        val n = xf.size
        val perAxis = scale.size > 1
        if (!perAxis) {
            val s = scale[0].toDouble()
            if (s == 0.0) throw OnnxMiniException("QuantizeLinear scale 为 0")
            val z = zp?.get(0) ?: 0
            for (i in 0 until n) {
                val q = round(xf[i].toDouble() / s).toInt() + z
                out[i] = clampInt(q, qmin, qmax)
            }
        } else {
            if (x.dims.size < 1) throw OnnxMiniException("QuantizeLinear 逐通道量化要求 x 至少 1 维")
            val axis = normalizeAxis(axisAttr, x.dims.size)
            val axisLen = x.dims[axis]
            if (scale.size != axisLen) throw OnnxMiniException("QuantizeLinear 逐通道 scale 长度 ${scale.size} 与 axis=$axis 维度 $axisLen 不符")
            if (zp != null && zp.size != axisLen) throw OnnxMiniException("QuantizeLinear 逐通道 zero_point 长度不符")
            val outer = product(x.dims, 0, axis)
            val inner = product(x.dims, axis + 1, x.dims.size)
            var idx = 0
            for (o in 0 until outer) {
                for (c in 0 until axisLen) {
                    val s = scale[c].toDouble()
                    if (s == 0.0) throw OnnxMiniException("QuantizeLinear scale 为 0")
                    val z = zp?.get(c) ?: 0
                    for (k in 0 until inner) {
                        val q = round(xf[idx].toDouble() / s).toInt() + z
                        out[idx] = clampInt(q, qmin, qmax)
                        idx++
                    }
                }
            }
        }
        env[outName] = OnnxTensor(outDtype, x.dims.copyOf(), ints = out)
    }
}

private class DequantizeLinearOp(
    private val xName: String, private val scaleName: String, private val zpName: String?, private val outName: String,
    private val axisAttr: Int
) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val x = requireTensor(env, xName)
        val xi = x.ints ?: throw OnnxMiniException("DequantizeLinear.x 需为 INT8/UINT8/INT32 张量")
        if (x.dtype != OnnxDtype.INT8 && x.dtype != OnnxDtype.UINT8 && x.dtype != OnnxDtype.INT32) {
            throw OnnxMiniException("DequantizeLinear.x 数据类型 ${x.dtype} 不受支持")
        }
        val scale = requireFloat(requireTensor(env, scaleName), "DequantizeLinear.x_scale")
        val zpT = zpName?.let { requireTensor(env, it) }
        val zp = zpT?.ints
        val out = FloatArray(xi.size)
        val n = xi.size
        val perAxis = scale.size > 1
        if (!perAxis) {
            val s = scale[0]
            val z = zp?.get(0) ?: 0
            for (i in 0 until n) out[i] = (xi[i] - z).toFloat() * s
        } else {
            if (x.dims.isEmpty()) throw OnnxMiniException("DequantizeLinear 逐通道量化要求 x 至少 1 维")
            val axis = normalizeAxis(axisAttr, x.dims.size)
            val axisLen = x.dims[axis]
            if (scale.size != axisLen) throw OnnxMiniException("DequantizeLinear 逐通道 scale 长度 ${scale.size} 与 axis=$axis 维度 $axisLen 不符")
            if (zp != null && zp.size != axisLen) throw OnnxMiniException("DequantizeLinear 逐通道 zero_point 长度不符")
            val outer = product(x.dims, 0, axis)
            val inner = product(x.dims, axis + 1, x.dims.size)
            var idx = 0
            for (o in 0 until outer) {
                for (c in 0 until axisLen) {
                    val s = scale[c]
                    val z = zp?.get(c) ?: 0
                    for (k in 0 until inner) {
                        out[idx] = (xi[idx] - z).toFloat() * s
                        idx++
                    }
                }
            }
        }
        env[outName] = OnnxTensor(OnnxDtype.FLOAT, x.dims.copyOf(), floats = out)
    }
}

// ---------------------------------------------------------------------------
// Conv / Relu / GlobalAveragePool / Flatten / Reshape / Gemm / Sigmoid / Softmax
// ---------------------------------------------------------------------------
private class ConvOp(
    private val xName: String, private val wName: String, private val bName: String?, private val outName: String,
    private val strides: IntArray, private val pads: IntArray, private val kernelShape: IntArray?
) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val x = requireTensor(env, xName)
        val w = requireTensor(env, wName)
        if (x.dtype != OnnxDtype.FLOAT || w.dtype != OnnxDtype.FLOAT) throw OnnxMiniException("Conv 输入/权重需为 FLOAT")
        if (x.dims.size != 4 || w.dims.size != 4) throw OnnxMiniException("Conv 仅支持 4D 输入/权重")
        val xf = requireFloat(x, "Conv.X")
        val wf = requireFloat(w, "Conv.W")
        val n = x.dims[0]
        val cin = x.dims[1]
        val h = x.dims[2]
        val ww = x.dims[3]
        val cout = w.dims[0]
        if (w.dims[1] != cin) throw OnnxMiniException("Conv 权重通道 ${w.dims[1]} 与输入通道 $cin 不符")
        val kh = w.dims[2]
        val kw = w.dims[3]
        if (kernelShape != null && (kernelShape[0] != kh || kernelShape[1] != kw)) throw OnnxMiniException("Conv kernel_shape 与权重不符")
        val bias = bName?.let { b ->
            val bt = requireTensor(env, b)
            val bf = requireFloat(bt, "Conv.B")
            if (bf.size != cout) throw OnnxMiniException("Conv 偏置长度 ${bf.size} 与输出通道 $cout 不符")
            bf
        }
        val sh = strides[0]
        val sw = strides[1]
        val padTop = pads[0]
        val padLeft = pads[1]
        val padBottom = pads[2]
        val padRight = pads[3]
        val hout = (h + padTop + padBottom - kh) / sh + 1
        val wout = (ww + padLeft + padRight - kw) / sw + 1
        if (hout <= 0 || wout <= 0) throw OnnxMiniException("Conv 输出尺寸非法 ${hout}x${wout}")
        val out = FloatArray(n * cout * hout * wout)
        val kernelArea = kh * kw
        val inPlane = h * ww
        for (ni in 0 until n) {
            for (co in 0 until cout) {
                val wCo = co * cin * kernelArea
                val outCo = (ni * cout + co) * hout * wout
                val biasV = bias?.get(co) ?: 0f
                for (oh in 0 until hout) {
                    val ih0 = oh * sh - padTop
                    for (ow in 0 until wout) {
                        val iw0 = ow * sw - padLeft
                        var acc = biasV
                        for (ci in 0 until cin) {
                            val xPlane = (ni * cin + ci) * inPlane
                            val wPlane = wCo + ci * kernelArea
                            for (ky in 0 until kh) {
                                val iy = ih0 + ky
                                if (iy < 0 || iy >= h) continue
                                val xRow = xPlane + iy * ww
                                val wRow = wPlane + ky * kw
                                for (kx in 0 until kw) {
                                    val ix = iw0 + kx
                                    if (ix < 0 || ix >= ww) continue
                                    acc += xf[xRow + ix] * wf[wRow + kx]
                                }
                            }
                        }
                        out[outCo + oh * wout + ow] = acc
                    }
                }
            }
        }
        env[outName] = OnnxTensor(OnnxDtype.FLOAT, intArrayOf(n, cout, hout, wout), floats = out)
    }
}

private class ReluOp(private val xName: String, private val outName: String) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val x = requireTensor(env, xName)
        val xf = requireFloat(x, "Relu.X")
        val out = FloatArray(xf.size)
        for (i in xf.indices) {
            val v = xf[i]
            out[i] = if (v > 0f) v else 0f
        }
        env[outName] = OnnxTensor(OnnxDtype.FLOAT, x.dims.copyOf(), floats = out)
    }
}

private class GlobalAveragePoolOp(private val xName: String, private val outName: String) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val x = requireTensor(env, xName)
        val xf = requireFloat(x, "GlobalAveragePool.X")
        if (x.dims.size < 2) throw OnnxMiniException("GlobalAveragePool 需要至少 2 维")
        val outer = x.dims[0] * x.dims[1]
        val spatial = xf.size / outer
        if (spatial <= 0) throw OnnxMiniException("GlobalAveragePool 空间尺寸为 0")
        val outDims = x.dims.copyOf()
        for (i in 2 until outDims.size) outDims[i] = 1
        val out = FloatArray(outer)
        for (o in 0 until outer) {
            var sum = 0f
            val base = o * spatial
            for (s in 0 until spatial) sum += xf[base + s]
            out[o] = sum / spatial
        }
        env[outName] = OnnxTensor(OnnxDtype.FLOAT, outDims, floats = out)
    }
}

private class FlattenOp(private val xName: String, private val outName: String, private val axisAttr: Int) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val x = requireTensor(env, xName)
        val rank = x.dims.size
        var axis = if (axisAttr < 0) axisAttr + rank else axisAttr
        if (axis < 0 || axis > rank) throw OnnxMiniException("Flatten axis=$axisAttr 超出秩 $rank")
        val d0 = product(x.dims, 0, axis)
        val d1 = product(x.dims, axis, rank)
        env[outName] = OnnxTensor(x.dtype, intArrayOf(d0, d1), floats = x.floats, ints = x.ints, longs = x.longs)
    }
}

private class ReshapeOp(private val xName: String, private val shapeName: String, private val outName: String, private val allowZero: Int) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val x = requireTensor(env, xName)
        val shapeT = requireTensor(env, shapeName)
        val shape = shapeT.longs ?: throw OnnxMiniException("Reshape.shape 需为 INT64 常量")
        val outDims = IntArray(shape.size)
        var inferAt = -1
        var known = 1
        for (i in shape.indices) {
            val s = shape[i].toInt()
            if (s == -1) {
                if (inferAt >= 0) throw OnnxMiniException("Reshape.shape 含多个 -1")
                inferAt = i
            } else if (s == 0 && allowZero != 0) {
                outDims[i] = 0
            } else if (s == 0) {
                if (i >= x.dims.size) throw OnnxMiniException("Reshape.shape 的 0 无法从输入维度复制")
                outDims[i] = x.dims[i]
                known *= outDims[i]
            } else {
                if (s < 0) throw OnnxMiniException("Reshape.shape 非法维度 $s")
                outDims[i] = s
                known *= s
            }
        }
        if (inferAt >= 0) {
            if (known <= 0 || x.numel % known != 0) throw OnnxMiniException("Reshape 无法推断 -1 维")
            outDims[inferAt] = x.numel / known
        }
        var total = 1
        for (d in outDims) total *= d
        if (total != x.numel) throw OnnxMiniException("Reshape 元素数量不符：${x.dims.joinToString("x")} → ${outDims.joinToString("x")}")
        env[outName] = OnnxTensor(x.dtype, outDims, floats = x.floats, ints = x.ints, longs = x.longs)
    }
}

private class GemmOp(
    private val aName: String, private val bName: String, private val cName: String?, private val outName: String,
    private val alpha: Float, private val beta: Float, private val transA: Int, private val transB: Int
) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val aT = requireTensor(env, aName)
        val bT = requireTensor(env, bName)
        if (aT.dtype != OnnxDtype.FLOAT || bT.dtype != OnnxDtype.FLOAT) throw OnnxMiniException("Gemm 输入需为 FLOAT")
        if (aT.dims.size != 2 || bT.dims.size != 2) throw OnnxMiniException("Gemm 仅支持二维输入")
        if (transA != 0 && transA != 1) throw OnnxMiniException("Gemm transA 非法")
        if (transB != 0 && transB != 1) throw OnnxMiniException("Gemm transB 非法")
        val a = requireFloat(aT, "Gemm.A")
        val b = requireFloat(bT, "Gemm.B")
        val m = if (transA == 1) aT.dims[1] else aT.dims[0]
        val k = if (transA == 1) aT.dims[0] else aT.dims[1]
        val kb = if (transB == 1) bT.dims[1] else bT.dims[0]
        val n = if (transB == 1) bT.dims[0] else bT.dims[1]
        if (k != kb) throw OnnxMiniException("Gemm 内维不匹配：$k vs $kb")
        val cArr: FloatArray? = cName?.let { cn ->
            val cT = requireTensor(env, cn)
            val cf = requireFloat(cT, "Gemm.C")
            if (cf.size != 1 && cf.size != n && cf.size != m * n) throw OnnxMiniException("Gemm.C 形状无法广播（numel=${cf.size}）")
            cf
        }
        val cSize = cArr?.size ?: 0
        val out = FloatArray(m * n)
        for (mm in 0 until m) {
            for (nn in 0 until n) {
                var acc = 0f
                if (transA == 0 && transB == 1) {
                    val aBase = mm * k
                    val bBase = nn * k
                    for (kk in 0 until k) acc += a[aBase + kk] * b[bBase + kk]
                } else if (transA == 0 && transB == 0) {
                    val aBase = mm * k
                    for (kk in 0 until k) acc += a[aBase + kk] * b[kk * n + nn]
                } else if (transA == 1 && transB == 1) {
                    val bBase = nn * k
                    for (kk in 0 until k) acc += a[kk * m + mm] * b[bBase + kk]
                } else {
                    for (kk in 0 until k) acc += a[kk * m + mm] * b[kk * n + nn]
                }
                var v = alpha * acc
                if (cArr != null) {
                    val cv = when {
                        cSize == 1 -> cArr[0]
                        cSize == n -> cArr[nn]
                        else -> cArr[mm * n + nn]
                    }
                    v += beta * cv
                }
                out[mm * n + nn] = v
            }
        }
        env[outName] = OnnxTensor(OnnxDtype.FLOAT, intArrayOf(m, n), floats = out)
    }
}

private class SigmoidOp(private val xName: String, private val outName: String) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val x = requireTensor(env, xName)
        val xf = requireFloat(x, "Sigmoid.X")
        val out = FloatArray(xf.size)
        for (i in xf.indices) out[i] = (1.0 / (1.0 + exp(-xf[i].toDouble()))).toFloat()
        env[outName] = OnnxTensor(OnnxDtype.FLOAT, x.dims.copyOf(), floats = out)
    }
}

private class SoftmaxOp(private val xName: String, private val outName: String, private val axisAttr: Int) : CompiledOp {
    override fun execute(env: MutableMap<String, OnnxTensor>) {
        val x = requireTensor(env, xName)
        val xf = requireFloat(x, "Softmax.X")
        val rank = x.dims.size
        val axis = if (axisAttr < 0) axisAttr + rank else axisAttr
        if (axis < 0 || axis >= rank) throw OnnxMiniException("Softmax axis=$axisAttr 超出秩 $rank")
        val outer = product(x.dims, 0, axis)
        val axisLen = x.dims[axis]
        val inner = product(x.dims, axis + 1, rank)
        val out = FloatArray(xf.size)
        for (o in 0 until outer) {
            for (i in 0 until inner) {
                var mx = Float.NEGATIVE_INFINITY
                for (a in 0 until axisLen) {
                    val v = xf[(o * axisLen + a) * inner + i]
                    if (v > mx) mx = v
                }
                var sum = 0.0
                for (a in 0 until axisLen) {
                    sum += exp((xf[(o * axisLen + a) * inner + i] - mx).toDouble())
                }
                for (a in 0 until axisLen) {
                    val idx = (o * axisLen + a) * inner + i
                    out[idx] = (exp((xf[idx] - mx).toDouble()) / sum).toFloat()
                }
            }
        }
        env[outName] = OnnxTensor(OnnxDtype.FLOAT, x.dims.copyOf(), floats = out)
    }
}
