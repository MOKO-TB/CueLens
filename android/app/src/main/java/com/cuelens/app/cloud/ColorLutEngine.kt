package com.cuelens.app.cloud

import androidx.annotation.OptIn
import androidx.compose.ui.graphics.Color
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.SingleColorLut
import com.cuelens.app.model.ColorLutPreset
import kotlin.math.roundToInt

/**
 * Media3 GPU 3D Color LUT（16×16×16 立方体查找表）生成器与预览着色映射。
 *
 * `SingleColorLut.createFromCube(cube)` 要求三维数组索引顺序为 `cube[b][g][r]`，
 * 像素打包为 ARGB int (`0xFF_RR_GG_BB`)，在 Media3 OpenGL Shader 中硬件实时执行。
 */
object ColorLutEngine {

    fun buildLutCube(preset: ColorLutPreset, size: Int = 16): Array<Array<IntArray>> {
        val denom = (size - 1).coerceAtLeast(1).toFloat()
        return Array(size) { bIdx ->
            val bIn = bIdx / denom
            Array(size) { gIdx ->
                val gIn = gIdx / denom
                IntArray(size) { rIdx ->
                    val rIn = rIdx / denom
                    val (rOut, gOut, bOut) = transformRgb(preset, rIn, gIn, bIn)
                    val ri = (rOut * 255f).roundToInt().coerceIn(0, 255)
                    val gi = (gOut * 255f).roundToInt().coerceIn(0, 255)
                    val bi = (bOut * 255f).roundToInt().coerceIn(0, 255)
                    (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
                }
            }
        }
    }

    fun transformRgb(preset: ColorLutPreset, r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        if (preset == ColorLutPreset.ORIGINAL) return Triple(r, g, b)

        val luma = 0.299f * r + 0.587f * g + 0.114f * b
        fun smoothContrast(v: Float, strength: Float): Float {
            val sCurve = v * v * (3f - 2f * v)
            return v * (1f - strength) + sCurve * strength
        }

        return when (preset) {
            ColorLutPreset.ORIGINAL -> Triple(r, g, b)

            ColorLutPreset.FILM_DAILY -> {
                val cr = smoothContrast(r, 0.34f)
                val cg = smoothContrast(g, 0.32f)
                val cb = smoothContrast(b, 0.30f)
                // 阴影略偏青绿，高光柔和暖色胶片质感
                val shadowWeight = (1f - luma).coerceIn(0f, 1f)
                val hiWeight = luma.coerceIn(0f, 1f)
                Triple(
                    (cr + 0.045f * hiWeight).coerceIn(0f, 1f),
                    (cg + 0.025f * shadowWeight + 0.015f * hiWeight).coerceIn(0f, 1f),
                    (cb + 0.055f * shadowWeight - 0.025f * hiWeight).coerceIn(0f, 1f)
                )
            }

            ColorLutPreset.CLEAN_PORTRAIT -> {
                val lift = 0.04f * (1f - luma)
                val sr = smoothContrast(r * 1.04f + lift, 0.18f)
                val sg = smoothContrast(g * 1.02f + lift, 0.16f)
                val sb = smoothContrast(b * 1.01f + lift, 0.14f)
                Triple(sr.coerceIn(0f, 1f), sg.coerceIn(0f, 1f), sb.coerceIn(0f, 1f))
            }

            ColorLutPreset.CYBER_NIGHT -> {
                val cr = smoothContrast(r * 0.94f, 0.48f)
                val cg = smoothContrast(g * 1.03f, 0.45f)
                val cb = smoothContrast(b * 1.12f, 0.45f)
                val shadow = (1f - luma).coerceIn(0f, 1f)
                Triple(
                    (cr + 0.05f * luma * luma).coerceIn(0f, 1f),
                    (cg + 0.05f * shadow).coerceIn(0f, 1f),
                    (cb + 0.11f * shadow).coerceIn(0f, 1f)
                )
            }

            ColorLutPreset.CAFE_WARM -> {
                val cr = smoothContrast(r * 1.09f + 0.02f, 0.28f)
                val cg = smoothContrast(g * 1.03f + 0.015f, 0.26f)
                val cb = smoothContrast(b * 0.87f + 0.01f, 0.22f)
                Triple(cr.coerceIn(0f, 1f), cg.coerceIn(0f, 1f), cb.coerceIn(0f, 1f))
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun createMedia3LutEffect(preset: ColorLutPreset): Effect? {
        if (preset == ColorLutPreset.ORIGINAL) return null
        return SingleColorLut.createFromCube(buildLutCube(preset, size = 16))
    }

    fun previewTintOverlay(preset: ColorLutPreset): Color = when (preset) {
        ColorLutPreset.ORIGINAL -> Color.Transparent
        ColorLutPreset.FILM_DAILY -> Color(0x160D9488)
        ColorLutPreset.CLEAN_PORTRAIT -> Color(0x14FFFBEB)
        ColorLutPreset.CYBER_NIGHT -> Color(0x221D4ED8)
        ColorLutPreset.CAFE_WARM -> Color(0x1DD97706)
    }
}
