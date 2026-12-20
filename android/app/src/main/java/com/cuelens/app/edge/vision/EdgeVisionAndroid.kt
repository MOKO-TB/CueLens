package com.cuelens.app.edge.vision

import android.content.Context
import android.content.res.AssetManager

/**
 * Android 侧资源加载与进程内单例：`assets/edge_vision/{manifest.json, shot_scale_int8.onnx, aesthetics_int8.onnx}`。
 *
 * 采用进程级缓存，加载只做一次（清单解析 + SHA-256 校验 + 两次加载期演练，耗时毫秒级）；
 * 模型缺失或校验失败时返回回退路由器，不抛异常、不影响相机/剪辑主流程。
 */
object EdgeVisionAndroidLoader {
    @Volatile
    private var cached: EdgeVisionModelRouter? = null

    fun from(context: Context): EdgeVisionModelRouter {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val router = load(context.applicationContext.assets)
            cached = router
            return router
        }
    }

    fun load(assets: AssetManager): EdgeVisionModelRouter =
        EdgeVisionModelRouter.loadFromAssets { path ->
            try {
                assets.open(path).use { it.readBytes() }
            } catch (_: Exception) {
                null
            }
        }

    /** 仅供测试重置缓存。 */
    fun resetForTest() {
        cached = null
    }
}
