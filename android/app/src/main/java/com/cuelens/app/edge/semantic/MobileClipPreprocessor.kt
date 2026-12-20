package com.cuelens.app.edge.semantic

import kotlin.math.min
import kotlin.math.round

/**
 * MobileCLIP-S0 图像预处理（纯 Kotlin，不依赖 Android；与 `tools/mobileclip/preprocessing.py` 逐运算一致）。
 *
 * 规格：任意 ARGB_8888 像素数组（0xFFRRGGBB）
 * 1) 短边缩放到 256：`newW/newH = round(w*256/h)`（round-half-even，与 Python `round` / `np.rint` 一致），
 *    另一维不小于 256；双线性插值采用 half-pixel center（align_corners=False，无抗锯齿），
 *    每个通道插值结果 `round`（half-even）并截断到 0..255；
 * 2) 中心裁切 256×256：`top=(newH-256)/2`、`left=(newW-256)/2`（整数除法向下取整）；
 * 3) NCHW float32，`k / 255f`（MobileCLIP 不使用 ImageNet 均值方差归一化）。
 *
 * 为了减少内存拷贝，直接按裁切后的输出坐标映射回原图采样，不分配整张缩放后的中间图。
 * 黄金单测（`MobileClipPreprocessingGoldenTest`）验证输出 uint8 CHW 的 SHA-256 与 Python 参考实现逐字节一致。
 */
object MobileClipPreprocessor {
    const val INPUT_SIZE = 256
    const val CHANNELS = 3
    const val INPUT_ELEMENTS = CHANNELS * INPUT_SIZE * INPUT_SIZE

    /** 短边缩放到 [outSize] 后的 (新宽, 新高)。 */
    fun resizedDims(width: Int, height: Int, outSize: Int = INPUT_SIZE): IntArray {
        require(width > 0 && height > 0) { "非法图像尺寸 ${width}x$height" }
        require(outSize > 0) { "非法输出尺寸 $outSize" }
        return if (height <= width) {
            val newH = outSize
            val newW = maxOf(outSize, round(width.toDouble() * outSize / height).toInt())
            intArrayOf(newW, newH)
        } else {
            val newW = outSize
            val newH = maxOf(outSize, round(height.toDouble() * outSize / width).toInt())
            intArrayOf(newW, newH)
        }
    }

    /** 预处理为 NCHW uint8（0..255，长度为 3*outSize*outSize）。 */
    fun toUint8Chw(pixels: IntArray, width: Int, height: Int, outSize: Int = INPUT_SIZE): ByteArray {
        require(pixels.size >= width * height) { "像素数组长度 ${pixels.size} 小于 ${width}x$height" }
        val dims = resizedDims(width, height, outSize)
        val newW = dims[0]
        val newH = dims[1]
        val top = (newH - outSize) / 2
        val left = (newW - outSize) / 2
        val scaleX = width.toFloat() / newW.toFloat()
        val scaleY = height.toFloat() / newH.toFloat()
        val maxX = (width - 1).toFloat()
        val maxY = (height - 1).toFloat()
        val plane = outSize * outSize
        val out = ByteArray(CHANNELS * plane)
        for (oy in 0 until outSize) {
            val ry = top + oy
            val sy = ((ry + 0.5f) * scaleY - 0.5f).coerceIn(0f, maxY)
            val y0 = kotlin.math.floor(sy.toDouble()).toInt()
            val y1 = min(y0 + 1, height - 1)
            val wy = sy - y0
            val row0 = y0 * width
            val row1 = y1 * width
            val dstRow = oy * outSize
            for (ox in 0 until outSize) {
                val rx = left + ox
                val sx = ((rx + 0.5f) * scaleX - 0.5f).coerceIn(0f, maxX)
                val x0 = kotlin.math.floor(sx.toDouble()).toInt()
                val x1 = min(x0 + 1, width - 1)
                val wx = sx - x0
                val c00 = pixels[row0 + x0]
                val c01 = pixels[row0 + x1]
                val c10 = pixels[row1 + x0]
                val c11 = pixels[row1 + x1]
                val idx = dstRow + ox
                out[idx] = interp((c00 shr 16) and 0xFF, (c01 shr 16) and 0xFF, (c10 shr 16) and 0xFF, (c11 shr 16) and 0xFF, wx, wy).toByte()
                out[plane + idx] = interp((c00 shr 8) and 0xFF, (c01 shr 8) and 0xFF, (c10 shr 8) and 0xFF, (c11 shr 8) and 0xFF, wx, wy).toByte()
                out[2 * plane + idx] = interp(c00 and 0xFF, c01 and 0xFF, c10 and 0xFF, c11 and 0xFF, wx, wy).toByte()
            }
        }
        return out
    }

    /** 预处理为 NCHW float32（k/255f，长度为 3*outSize*outSize）。 */
    fun toChw(pixels: IntArray, width: Int, height: Int, outSize: Int = INPUT_SIZE): FloatArray {
        val u8 = toUint8Chw(pixels, width, height, outSize)
        return FloatArray(u8.size) { i -> (u8[i].toInt() and 0xFF) / 255f }
    }

    private fun interp(a: Int, b: Int, c: Int, d: Int, wx: Float, wy: Float): Int {
        val top = a * (1f - wx) + b * wx
        val bottom = c * (1f - wx) + d * wx
        val v = top * (1f - wy) + bottom * wy
        return round(v).toInt().coerceIn(0, 255)
    }
}
