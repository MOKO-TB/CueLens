package com.cuelens.app.edge.semantic

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.cuelens.app.data.ClipEntity
import java.io.File

/**
 * Android 侧本地语义缓存位置：`filesDir/edge_semantic/semantic_embeddings.tsv`。
 * 位于应用私有 filesDir 下，随「隐私与数据管理 → 全部清除」（LocalDataWiper 清理 filesDir 子项）一并删除。
 */
object SemanticAndroidCache {
    const val CACHE_DIR = "edge_semantic"
    const val CACHE_FILE = "semantic_embeddings.tsv"

    fun cacheDir(context: Context): File = File(context.applicationContext.filesDir, CACHE_DIR)

    fun cache(context: Context): SemanticEmbeddingCache =
        SemanticEmbeddingCache(File(cacheDir(context), CACHE_FILE))
}

/**
 * Android 侧 MobileCLIP 可插拔后端的装配入口（进程级缓存）：
 * - 从 `assets/edge_mobileclip/` 探测清单与模型资产（当前构建未随包分发权重，返回 Missing）；
 * - 默认注入 [UnavailableMobileClipRunner]（当前构建未集成端侧 ONNX Runtime），因此无论资产是否存在，
 *   后端都会如实报告未启用并回退到现有 24 维特征 + 关键词/标签检索；
 * - 未来接入推理运行时后，只需在此注入自定义 [MobileClipModelRunner] 并把清单/权重放入资产目录，
 *   其余分词、预处理、缓存、检索、打分校准与界面状态均为现成链路。
 */
object MobileClipAndroidLoader {
    /** 如实标注未启用原因：不虚构端侧语义推理能力。 */
    const val RUNTIME_UNAVAILABLE_REASON =
        "当前构建未集成端侧 ONNX 推理运行时（离线构建约束，且现有 sherpa-onnx AAR 自带同名 libonnxruntime.so）；模型资产亦未随包分发"

    @Volatile
    private var cached: MobileClipSemanticBackend? = null

    fun from(context: Context): MobileClipSemanticBackend {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val backend = load(context.applicationContext.assets)
            cached = backend
            return backend
        }
    }

    fun load(
        assets: AssetManager,
        runner: MobileClipModelRunner = UnavailableMobileClipRunner(RUNTIME_UNAVAILABLE_REASON)
    ): MobileClipSemanticBackend {
        val state = MobileClipAssetProbe.probe { path ->
            try {
                assets.open(path).use { it.readBytes() }
            } catch (_: Exception) {
                null
            }
        }
        return MobileClipSemanticBackend(state, runner)
    }

    /** 仅供测试重置缓存。 */
    fun resetForTest() {
        cached = null
    }
}

/** 相册页 / 后台索引共用同一套服务装配（MobileCLIP 后端 + 本地向量缓存）。 */
object SemanticAlbumServices {
    fun service(context: Context): SemanticRetrievalService =
        SemanticRetrievalService(
            mobileClipBackend = MobileClipAndroidLoader.from(context),
            cache = SemanticAndroidCache.cache(context)
        )
}

/**
 * Bitmap → 纯 Kotlin 预处理输入。超过 [maxSide] 时先等比缩小（双线性过滤）以限制像素数组内存占用
 * （MobileCLIP 预处理还会把短边缩放到 256，先缩到 ≤384 对最终 256×256 输入影响很小；仅用于端侧索引）。
 */
fun Bitmap.toSemanticImageInput(maxSide: Int = 384): SemanticImageInput {
    val src = if (maxSide > 0 && (width > maxSide || height > maxSide)) {
        val scale = maxSide.toFloat() / maxOf(width, height)
        val w = (width * scale).toInt().coerceAtLeast(1)
        val h = (height * scale).toInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(this, w, h, true)
    } else {
        this
    }
    // 先取出宽高：缩放副本 recycle 后再访问 width/height 会抛 IllegalStateException
    val w = src.width
    val h = src.height
    val pixels = IntArray(w * h)
    src.getPixels(pixels, 0, w, 0, 0, w, h)
    if (src !== this) src.recycle()
    return SemanticImageInput(pixels, w, h)
}

/**
 * 视频关键帧抽取：与现有 `EdgeVisualSemanticEngine.analyzeClipVisuals` 相同的 3 个采样点
 * （时长 1/5、1/2、4/5，OPTION_CLOSEST_SYNC），转为 [SemanticImageInput] 列表。
 * 仅当 MobileCLIP 后端真正启用（已注入推理运行时）时才会被调用；失败返回空列表，由调用方回退。
 */
object MobileClipKeyframeExtractor {
    fun extractFrames(
        filePath: String,
        durationMs: Long,
        maxFrames: Int = 3,
        maxSide: Int = 384
    ): List<SemanticImageInput> {
        val file = File(filePath)
        if (!file.exists() || file.length() == 0L || maxFrames <= 0) return emptyList()
        val retriever = MediaMetadataRetriever()
        val frames = ArrayList<SemanticImageInput>(maxFrames)
        try {
            retriever.setDataSource(file.absolutePath)
            val dur = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: durationMs)
                .coerceAtLeast(600L)
            val samplePoints = if (maxFrames == 3) {
                listOf(dur / 5L, dur / 2L, (dur * 4L) / 5L)
            } else {
                (1..maxFrames).map { (dur * it / (maxFrames + 1L)) }
            }
            for (tMs in samplePoints) {
                val bmp = retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                try {
                    frames.add(bmp.toSemanticImageInput(maxSide))
                } finally {
                    bmp.recycle()
                }
            }
        } catch (_: Exception) {
            return emptyList()
        } finally {
            runCatching { retriever.release() }
        }
        return frames
    }

    /**
     * 若 MobileCLIP 后端已启用则为片段计算并缓存 512 维语义向量（已缓存且指纹一致时跳过重复抽帧）；
     * 回退模式下直接返回 false，不触碰文件与缓存。
     */
    fun indexClipIfActive(
        service: SemanticRetrievalService,
        clip: ClipEntity,
        maxFrames: Int = 3
    ): Boolean {
        if (!service.isNeuralActive()) return false
        if (service.cachedEmbedding(clip) != null) return true
        val frames = extractFrames(clip.filePath, clip.durationMs, maxFrames)
        if (frames.isEmpty()) return false
        return service.indexClip(clip, frames)
    }
}
