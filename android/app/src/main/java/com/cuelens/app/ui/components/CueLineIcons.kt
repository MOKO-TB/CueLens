package com.cuelens.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 简洁大方的单色简笔画矢量图标集（24×24，仅描边无实心填充，替代界面内的彩色 emoji）。
 */
object CueLineIcons {
    private val StrokePaint = SolidColor(Color.Black)
    private const val STROKE_W = 1.65f

    /**
     * AI 配参 / 智能优化（替代 ✨）：空心四角星轮廓 + 右上轻巧十字微光。
     */
    val AiTune: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineAiTune",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(10.5f, 4.2f)
                quadTo(10.8f, 10.7f, 17.3f, 11.0f)
                quadTo(10.8f, 11.3f, 10.5f, 17.8f)
                quadTo(10.2f, 11.3f, 3.7f, 11.0f)
                quadTo(10.2f, 10.7f, 10.5f, 4.2f)
                close()
            }
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(18.5f, 4.0f)
                lineTo(18.5f, 7.6f)
                moveTo(16.7f, 5.8f)
                lineTo(20.3f, 5.8f)
            }
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(18.0f, 16.5f)
                lineTo(18.0f, 19.3f)
                moveTo(16.6f, 17.9f)
                lineTo(19.4f, 17.9f)
            }
        }.build()
    }

    /**
     * 分镜预演 / 场记板（替代 🎬）：极简圆角框 + 顶部横条与两道斜线。
     */
    val Storyboard: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineStoryboard",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.0f, 7.5f)
                lineTo(20.0f, 7.5f)
                lineTo(20.0f, 18.0f)
                quadTo(20.0f, 19.5f, 18.5f, 19.5f)
                lineTo(5.5f, 19.5f)
                quadTo(4.0f, 19.5f, 4.0f, 18.0f)
                close()
            }
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.0f, 7.5f)
                lineTo(5.0f, 4.5f)
                lineTo(19.0f, 4.5f)
                lineTo(20.0f, 7.5f)
                moveTo(9.0f, 4.5f)
                lineTo(7.8f, 7.5f)
                moveTo(14.5f, 4.5f)
                lineTo(13.3f, 7.5f)
            }
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(10.0f, 11.2f)
                lineTo(15.0f, 13.8f)
                lineTo(10.0f, 16.4f)
                close()
            }
        }.build()
    }

    /**
     * 配乐 / 音符（替代 🎵）：简洁单线八分音符。
     */
    val MusicNote: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineMusicNote",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(11.0f, 17.5f)
                lineTo(11.0f, 5.2f)
                lineTo(18.0f, 3.8f)
                lineTo(18.0f, 15.2f)
            }
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(11.0f, 17.5f)
                curveTo(11.0f, 19.0f, 9.5f, 20.0f, 7.8f, 20.0f)
                curveTo(6.1f, 20.0f, 5.0f, 19.0f, 5.0f, 17.5f)
                curveTo(5.0f, 16.0f, 6.3f, 15.0f, 8.0f, 15.0f)
                curveTo(9.7f, 15.0f, 11.0f, 16.0f, 11.0f, 17.5f)
                close()
            }
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(18.0f, 15.2f)
                curveTo(18.0f, 16.6f, 16.8f, 17.6f, 15.2f, 17.6f)
                curveTo(13.8f, 17.6f, 12.8f, 16.6f, 12.8f, 15.2f)
                curveTo(12.8f, 13.8f, 13.9f, 12.9f, 15.4f, 12.9f)
                curveTo(16.9f, 12.9f, 18.0f, 13.8f, 18.0f, 15.2f)
                close()
            }
        }.build()
    }

    /**
     * 全片编排 / 时间线序列（替代 🌐）：三段错落横轨线描。
     */
    val FullTimeline: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineFullTimeline",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.0f, 6.5f)
                lineTo(14.5f, 6.5f)
                moveTo(17.5f, 6.5f)
                lineTo(20.0f, 6.5f)
                moveTo(4.0f, 12.0f)
                lineTo(9.0f, 12.0f)
                moveTo(12.0f, 12.0f)
                lineTo(20.0f, 12.0f)
                moveTo(4.0f, 17.5f)
                lineTo(17.0f, 17.5f)
            }
        }.build()
    }

    /**
     * 仅改片段 / 取景准星框（替代 🎯）：四角折线取景框 + 中心圆环。
     */
    val TargetClip: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineTargetClip",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // 左上
                moveTo(4.0f, 8.5f)
                lineTo(4.0f, 5.5f)
                quadTo(4.0f, 4.0f, 5.5f, 4.0f)
                lineTo(8.5f, 4.0f)
                // 右上
                moveTo(15.5f, 4.0f)
                lineTo(18.5f, 4.0f)
                quadTo(20.0f, 4.0f, 20.0f, 5.5f)
                lineTo(20.0f, 8.5f)
                // 右下
                moveTo(20.0f, 15.5f)
                lineTo(20.0f, 18.5f)
                quadTo(20.0f, 20.0f, 18.5f, 20.0f)
                lineTo(15.5f, 20.0f)
                // 左下
                moveTo(8.5f, 20.0f)
                lineTo(5.5f, 20.0f)
                quadTo(4.0f, 20.0f, 4.0f, 18.5f)
                lineTo(4.0f, 15.5f)
            }
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12.0f, 8.8f)
                curveTo(13.8f, 8.8f, 15.2f, 10.2f, 15.2f, 12.0f)
                curveTo(15.2f, 13.8f, 13.8f, 15.2f, 12.0f, 15.2f)
                curveTo(10.2f, 15.2f, 8.8f, 13.8f, 8.8f, 12.0f)
                curveTo(8.8f, 10.2f, 10.2f, 8.8f, 12.0f, 8.8f)
                close()
            }
        }.build()
    }

    /**
     * 运镜手感教练：双水平恒速走廊线 + 流畅 S 形速度曲线。
     */
    val MovementCoach: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineMovementCoach",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.5f, 7.5f)
                lineTo(20.5f, 7.5f)
                moveTo(3.5f, 16.5f)
                lineTo(20.5f, 16.5f)
            }
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.5f, 13.5f)
                curveTo(6.5f, 13.5f, 8.0f, 9.2f, 11.5f, 11.8f)
                curveTo(14.5f, 14.0f, 17.0f, 10.2f, 20.5f, 11.2f)
            }
        }.build()
    }

    /**
     * 节奏心电图：圆角框内极简脉搏折线。
     */
    val PacingPulse: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLinePacingPulse",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.5f, 12.5f)
                lineTo(7.0f, 12.5f)
                lineTo(9.2f, 6.2f)
                lineTo(12.2f, 17.8f)
                lineTo(14.8f, 9.8f)
                lineTo(16.8f, 12.5f)
                lineTo(20.5f, 12.5f)
            }
        }.build()
    }

    /**
     * 存储体检与回收站：极简圆角垃圾桶轮廓 + 循环回箭头。
     */
    val StorageTrash: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineStorageTrash",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.5f, 7.2f)
                lineTo(19.5f, 7.2f)
                moveTo(9.2f, 7.2f)
                lineTo(9.8f, 4.5f)
                lineTo(14.2f, 4.5f)
                lineTo(14.8f, 7.2f)
                moveTo(6.8f, 7.2f)
                lineTo(7.8f, 18.8f)
                quadTo(8.0f, 20.0f, 9.2f, 20.0f)
                lineTo(14.8f, 20.0f)
                quadTo(16.0f, 20.0f, 16.2f, 18.8f)
                lineTo(17.2f, 7.2f)
                moveTo(10.4f, 11.2f)
                lineTo(10.4f, 16.2f)
                moveTo(13.6f, 11.2f)
                lineTo(13.6f, 16.2f)
            }
        }.build()
    }

    /**
     * 动势顺剪：两枚错落箭头 + 中间切口竖线。
     */
    val ActionCut: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineActionCut",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12.0f, 4.5f)
                lineTo(12.0f, 19.5f)
                moveTo(3.5f, 10.0f)
                lineTo(9.0f, 10.0f)
                lineTo(7.2f, 8.0f)
                moveTo(15.0f, 14.0f)
                lineTo(20.5f, 14.0f)
                lineTo(18.7f, 16.0f)
            }
        }.build()
    }

    /**
     * 拍单离线分享卡：极简卡片框 + 三条打卡清单线。
     */
    val ShareCard: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineShareCard",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.0f, 5.5f)
                quadTo(5.0f, 4.0f, 6.5f, 4.0f)
                lineTo(17.5f, 4.0f)
                quadTo(19.0f, 4.0f, 19.0f, 5.5f)
                lineTo(19.0f, 18.5f)
                quadTo(19.0f, 20.0f, 17.5f, 20.0f)
                lineTo(6.5f, 20.0f)
                quadTo(5.0f, 20.0f, 5.0f, 18.5f)
                close()
                moveTo(8.5f, 9.0f)
                lineTo(15.5f, 9.0f)
                moveTo(8.5f, 12.5f)
                lineTo(14.0f, 12.5f)
                moveTo(8.5f, 16.0f)
                lineTo(12.2f, 16.0f)
            }
        }.build()
    }

    /**
     * 导出前质检：极简盾牌轮廓 + 居中对勾。
     */
    val QaCheck: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineQaCheck",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12.0f, 3.8f)
                lineTo(18.8f, 6.6f)
                lineTo(18.8f, 11.8f)
                curveTo(18.8f, 16.0f, 15.8f, 18.8f, 12.0f, 20.4f)
                curveTo(8.2f, 18.8f, 5.2f, 16.0f, 5.2f, 11.8f)
                lineTo(5.2f, 6.6f)
                close()
                moveTo(8.9f, 12.1f)
                lineTo(11.1f, 14.3f)
                lineTo(15.4f, 9.9f)
            }
        }.build()
    }

    /**
     * 数字场记板：极简斜纹翻板 + 方正板面。
     */
    val Clapperboard: ImageVector by lazy {
        ImageVector.Builder(
            name = "CueLineClapperboard",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = StrokePaint,
                strokeLineWidth = STROKE_W,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.0f, 8.8f)
                lineTo(20.0f, 8.8f)
                lineTo(20.0f, 18.4f)
                quadTo(20.0f, 19.6f, 18.8f, 19.6f)
                lineTo(5.2f, 19.6f)
                quadTo(4.0f, 19.6f, 4.0f, 18.4f)
                close()
                moveTo(4.0f, 8.8f)
                lineTo(4.8f, 5.0f)
                lineTo(19.2f, 5.0f)
                lineTo(20.0f, 8.8f)
                moveTo(8.8f, 5.0f)
                lineTo(7.4f, 8.8f)
                moveTo(13.6f, 5.0f)
                lineTo(12.2f, 8.8f)
                moveTo(7.2f, 14.0f)
                lineTo(16.8f, 14.0f)
            }
        }.build()
    }
}
