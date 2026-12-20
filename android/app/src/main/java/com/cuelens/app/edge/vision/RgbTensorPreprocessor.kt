package com.cuelens.app.edge.vision

import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.round

/**
 * 自研端侧景别/美学模型的输入预处理（纯 Kotlin，与 `tools/edge_vision/preprocessing.py` 逐运算对齐）。
 *
 * 规格：任意 RGB 图像 → 双线性缩放到 48×48（half-pixel center，align_corners=False）→ 每个通道
 * 取整到 0..255 后除以 255 → NCHW（3×48×48）float 数组。取整到 uint8 再 /255 与训练时
 * `resize_to_input + rgb_u8_to_chw` 的数值路径一致。
 */
object RgbTensorPreprocessor {
    const val INPUT_SIZE = 48
    const val INPUT_CHANNELS = 3
    const val INPUT_ELEMENTS = INPUT_CHANNELS * INPUT_SIZE * INPUT_SIZE

    /** 把 ARGB_8888 像素数组（Android `Bitmap.getPixels` 排布，0xFFRRGGBB）缩放并归一化为 NCHW。 */
    fun chwFromArgbPixels(pixels: IntArray, srcW: Int, srcH: Int, outSize: Int = INPUT_SIZE): FloatArray {
        if (srcW <= 0 || srcH <= 0 || pixels.size < srcW * srcH || outSize <= 0) {
            throw IllegalArgumentException("非法输入：${srcW}x${srcH} pixels=${pixels.size} out=$outSize")
        }
        val out = FloatArray(INPUT_CHANNELS * outSize * outSize)
        val plane = outSize * outSize
        val x0 = IntArray(outSize)
        val x1 = IntArray(outSize)
        val wx = FloatArray(outSize)
        val y0 = IntArray(outSize)
        val y1 = IntArray(outSize)
        val wy = FloatArray(outSize)
        fillAxis(srcW, outSize, x0, x1, wx)
        fillAxis(srcH, outSize, y0, y1, wy)
        for (oy in 0 until outSize) {
            val row0 = y0[oy] * srcW
            val row1 = y1[oy] * srcW
            val wyv = wy[oy]
            val dstRow = oy * outSize
            for (ox in 0 until outSize) {
                val c00 = pixels[row0 + x0[ox]]
                val c01 = pixels[row0 + x1[ox]]
                val c10 = pixels[row1 + x0[ox]]
                val c11 = pixels[row1 + x1[ox]]
                val wxv = wx[ox]
                val r = interp((c00 shr 16) and 0xFF, (c01 shr 16) and 0xFF, (c10 shr 16) and 0xFF, (c11 shr 16) and 0xFF, wxv, wyv)
                val g = interp((c00 shr 8) and 0xFF, (c01 shr 8) and 0xFF, (c10 shr 8) and 0xFF, (c11 shr 8) and 0xFF, wxv, wyv)
                val b = interp(c00 and 0xFF, c01 and 0xFF, c10 and 0xFF, c11 and 0xFF, wxv, wyv)
                val idx = dstRow + ox
                out[idx] = r / 255f
                out[plane + idx] = g / 255f
                out[2 * plane + idx] = b / 255f
            }
        }
        return out
    }

    /**
     * 直接从 CameraX YUV_420_888 的三个平面采样 48×48 RGB（按 rotationDegrees 摆正到显示方向）。
     *
     * 输出坐标先换算为显示空间连续坐标，再映射回源 Y 平面，对 Y / Cb / Cr 分别做双线性插值后
     * 按 BT.601 full-range 转 RGB（线性变换与插值可交换，等价于对 RGB 做双线性）。
     * 返回与 [chwFromArgbPixels] 相同的 NCHW 归一化 float 数组。
     */
    fun sampleYuv420ToChw(
        y: ByteBuffer,
        u: ByteBuffer,
        v: ByteBuffer,
        yRowStride: Int,
        yPixelStride: Int,
        uRowStride: Int,
        uPixelStride: Int,
        vRowStride: Int,
        vPixelStride: Int,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        outSize: Int = INPUT_SIZE
    ): FloatArray {
        if (width <= 0 || height <= 0) throw IllegalArgumentException("非法帧尺寸 ${width}x$height")
        val rot = normalizeRotationDegrees(rotationDegrees)
        val dispW = if (rot == 90 || rot == 270) height else width
        val dispH = if (rot == 90 || rot == 270) width else height
        val chromaW = (width + 1) / 2
        val chromaH = (height + 1) / 2
        val out = FloatArray(INPUT_CHANNELS * outSize * outSize)
        val plane = outSize * outSize
        val dispToOutX = dispW.toFloat() / outSize
        val dispToOutY = dispH.toFloat() / outSize
        val invDispW = 1f / dispW
        val invDispH = 1f / dispH
        for (oy in 0 until outSize) {
            val fy = ((oy + 0.5f) * dispToOutY - 0.5f).coerceIn(0f, (dispH - 1).toFloat())
            val vNorm = (fy + 0.5f) * invDispH
            for (ox in 0 until outSize) {
                val fx = ((ox + 0.5f) * dispToOutX - 0.5f).coerceIn(0f, (dispW - 1).toFloat())
                val uNorm = (fx + 0.5f) * invDispW
                var sx: Float
                var sy: Float
                when (rot) {
                    90 -> {
                        sx = vNorm * width - 0.5f
                        sy = (1f - uNorm) * height - 0.5f
                    }
                    180 -> {
                        sx = (1f - uNorm) * width - 0.5f
                        sy = (1f - vNorm) * height - 0.5f
                    }
                    270 -> {
                        sx = (1f - vNorm) * width - 0.5f
                        sy = uNorm * height - 0.5f
                    }
                    else -> {
                        sx = uNorm * width - 0.5f
                        sy = vNorm * height - 0.5f
                    }
                }
                sx = sx.coerceIn(0f, (width - 1).toFloat())
                sy = sy.coerceIn(0f, (height - 1).toFloat())
                val yv = bilinear(y, width, height, yRowStride, yPixelStride, sx, sy)
                val cx = (sx * 0.5f).coerceIn(0f, (chromaW - 1).toFloat())
                val cy = (sy * 0.5f).coerceIn(0f, (chromaH - 1).toFloat())
                val cb = bilinear(u, chromaW, chromaH, uRowStride, uPixelStride, cx, cy) - 128f
                val cr = bilinear(v, chromaW, chromaH, vRowStride, vPixelStride, cx, cy) - 128f
                val r = roundClamp255(yv + 1.402f * cr)
                val g = roundClamp255(yv - 0.344136f * cb - 0.714136f * cr)
                val b = roundClamp255(yv + 1.772f * cb)
                val idx = oy * outSize + ox
                out[idx] = r / 255f
                out[plane + idx] = g / 255f
                out[2 * plane + idx] = b / 255f
            }
        }
        return out
    }

    /** 旋转角归一到 0/90/180/270（45° 就近取整），与 `EdgeFrameAnalyzer.normalizeRotationDegrees` 一致。 */
    fun normalizeRotationDegrees(rotationDegrees: Int): Int {
        val r = ((rotationDegrees % 360) + 360) % 360
        return when {
            r < 45 || r >= 315 -> 0
            r < 135 -> 90
            r < 225 -> 180
            else -> 270
        }
    }

    private fun fillAxis(srcLen: Int, outLen: Int, i0: IntArray, i1: IntArray, w: FloatArray) {
        val scale = srcLen.toFloat() / outLen.toFloat()
        val maxPos = (srcLen - 1).toFloat()
        for (i in 0 until outLen) {
            val pos = ((i + 0.5f) * scale - 0.5f).coerceIn(0f, maxPos)
            val lo = floor(pos).toInt()
            val hi = min(lo + 1, srcLen - 1)
            i0[i] = lo
            i1[i] = hi
            w[i] = pos - lo
        }
    }

    private fun interp(a: Int, b: Int, c: Int, d: Int, wx: Float, wy: Float): Float {
        val top = a * (1f - wx) + b * wx
        val bottom = c * (1f - wx) + d * wx
        val v = top * (1f - wy) + bottom * wy
        return round(v.toDouble()).toInt().coerceIn(0, 255).toFloat()
    }

    private fun bilinear(buf: ByteBuffer, w: Int, h: Int, rowStride: Int, pixelStride: Int, x: Float, y: Float): Float {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val wx = x - x0
        val wy = y - y0
        val a = read(buf, y0 * rowStride + x0 * pixelStride)
        val b = read(buf, y0 * rowStride + x1 * pixelStride)
        val c = read(buf, y1 * rowStride + x0 * pixelStride)
        val d = read(buf, y1 * rowStride + x1 * pixelStride)
        val top = a * (1f - wx) + b * wx
        val bottom = c * (1f - wx) + d * wx
        return top * (1f - wy) + bottom * wy
    }

    private fun read(buf: ByteBuffer, index: Int): Float =
        if (index >= 0 && index < buf.limit()) (buf.get(index).toInt() and 0xFF).toFloat() else 0f

    private fun roundClamp255(v: Float): Float = round(v.toDouble()).toInt().coerceIn(0, 255).toFloat()
}
