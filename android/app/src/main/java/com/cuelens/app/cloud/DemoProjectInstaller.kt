package com.cuelens.app.cloud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.CueDatabase
import com.cuelens.app.data.CueRepository
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.util.ThumbnailManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.math.roundToInt

/**
 * 首次启动/项目页一键安装演示工程。视频由 Canvas + MediaCodec 在本地实时生成，
 * 不读取相册、不访问网络，不使用任何外部版权画面。
 *
 * R18 起安装 / 重置规则集中在纯 Kotlin [DemoProjectInstallerCore]：
 * - 首次安装与重复安装（复用当前版本演示，不重复渲染）；
 * - 重置默认新建独立演示副本；覆盖旧示例必须核对 isDemoData 演示标识并确认；
 * - 禁止按标题删除用户工程；安装失败清理本次临时目录、半成品工程与本次新生成的视频文件。
 */
object DemoProjectInstaller {
    private const val WIDTH = 640
    private const val HEIGHT = 360
    private const val BITRATE = 1_200_000
    private val installMutex = Mutex()

    private fun automaticDemoBlockFile(context: Context) =
        File(context.noBackupFilesDir, "demo_auto_start_disabled")

    internal fun isAutomaticDemoDisabled(context: Context): Boolean =
        automaticDemoBlockFile(context).isFile

    internal suspend fun <T> withLocalDataWipe(context: Context, wipe: () -> T): T =
        installMutex.withLock {
            // 清除前记住用户选择。此空文件不含工程数据，系统清除应用存储时会一起删除。
            val marker = automaticDemoBlockFile(context)
            check(marker.isFile || marker.createNewFile()) { "无法禁用自动生成演示工程" }
            wipe()
        }

    private val SCENE_LABELS = listOf(
        "窗边自习区全景",
        "推门入座转场",
        "窗边自习桌中景",
        "桌面与饮品细节",
        "现场口述（限定范围）"
    )

    private fun core(context: Context): DemoProjectInstallerCore {
        val appContext = context.applicationContext
        val dao = CueDatabase.getInstance(appContext).cueDao()
        val repository = CueRepository(appContext)
        val store = object : DemoProjectStore {
            override suspend fun allProjects(): List<ProjectEntity> = dao.getAllProjectsOnce()
            override suspend fun insertProject(project: ProjectEntity): Long = dao.insertProject(project)
            override suspend fun insertSlots(slots: List<ShotSlotEntity>) = dao.insertSlots(slots)
            override suspend fun getSlots(projectId: Long): List<ShotSlotEntity> = dao.getSlots(projectId)
            override suspend fun insertClip(clip: ClipEntity): Long = dao.insertClip(clip)
            override suspend fun insertFacts(facts: List<FactCheckEntity>) = dao.insertFactChecks(facts)
            override suspend fun deleteProject(projectId: Long) {
                repository.deleteProject(projectId)
            }
        }
        return DemoProjectInstallerCore(
            store = store,
            demoDir = File(appContext.filesDir, "demo_clips"),
            stagingRoot = File(appContext.filesDir, "demo_clips_staging"),
            renderVideo = { outFile, sceneIndex -> renderDemoVideo(outFile, sceneIndex) },
            thumbnailFor = { path -> ThumbnailManager.generateThumbnail(appContext, path).orEmpty() }
        )
    }

    /**
     * 首次启动：仅当没有任何用户工程时自动安装演示。
     * - 已有当前版本演示 → 复用；
     * - 仅有旧版演示（如 v0.22.0 的街角咖啡）→ 新建当前版本演示副本，旧演示保留；
     * - 已有用户真实工程 → 不自动安装。
     */
    suspend fun ensureFirstLaunchDemo(context: Context): Long? = installMutex.withLock {
        if (isAutomaticDemoDisabled(context)) return@withLock null
        val dao = CueDatabase.getInstance(context).cueDao()
        val projects = dao.getAllProjectsOnce()
        projects.firstOrNull { DemoProjectFactory.isCurrentDemoProject(it) }?.let { return@withLock it.id }
        if (projects.any { !it.isDemoData }) return@withLock null
        core(context).installOrReuse().projectId
    }

    /** 一键体验：复用当前版本演示；不存在（或只有旧版演示）时新建一份独立副本。 */
    suspend fun install(context: Context): Long = installMutex.withLock {
        core(context).installOrReuse().projectId
    }

    /**
     * 重置演示：默认新建独立副本；覆盖旧示例仅在目标带演示标识且 confirmOverwrite=true 时执行，
     * 且先建新副本成功后再删除旧演示；用户工程（即使同名）永不被删除。
     */
    suspend fun reset(
        context: Context,
        overwriteDemoId: Long? = null,
        confirmOverwrite: Boolean = false
    ): DemoResetOutcome = installMutex.withLock {
        core(context).reset(overwriteDemoId, confirmOverwrite)
    }

    /**
     * 时间胶囊面板的「载入演示时间胶囊素材」：复用已生成的 5 段演示视频（不新增编码 / 不读相册 / 不联网），
     * 写入 1 个独立的演示历史素材工程（9 段片段，覆盖去年今日 / 本学期 / 同店二刷 / 旅行重温）。
     * 全部记录 isDemoData=true 且带「演示数据」标记；仅在用户主动点击时调用。
     */
    suspend fun installTimeCapsuleDemo(context: Context): Long = installMutex.withLock {
        val dao = CueDatabase.getInstance(context).cueDao()
        val all = dao.getAllProjectsOnce()
        // 必须同时核对演示标识与标题：同名用户工程绝不能被当作演示工程复用或写入。
        all.firstOrNull { it.isDemoData && it.title == DemoProjectFactory.TIME_CAPSULE_DEMO_TITLE }
            ?.let { return@withLock it.id }

        val existingBase = all.firstOrNull { DemoProjectFactory.isCurrentDemoProject(it) }
        var videos: List<ClipEntity> = if (existingBase != null) {
            dao.getClipsForProject(existingBase.id).filter { it.filePath.isNotBlank() && File(it.filePath).exists() }
        } else {
            emptyList()
        }
        if (videos.isEmpty()) {
            val baseId = core(context).installOrReuse().projectId
            videos = dao.getClipsForProject(baseId).filter { it.filePath.isNotBlank() && File(it.filePath).exists() }
        }
        if (videos.isEmpty()) {
            throw IllegalStateException("未找到可用的演示视频文件，请稍后重试")
        }

        val seed = DemoProjectFactory.buildTimeCapsuleDemoSeed(projectId = 0L)
        val projectId = dao.insertProject(seed.project)
        try {
            seed.clips.forEachIndexed { index, clip ->
                val src = videos[seed.sourceSceneIndices.getOrElse(index) { index } % videos.size]
                val thumb = src.thumbnailPath.ifBlank {
                    ThumbnailManager.generateThumbnail(context, src.filePath).orEmpty()
                }
                dao.insertClip(
                    clip.copy(
                        projectId = projectId,
                        filePath = src.filePath,
                        thumbnailPath = thumb
                    )
                )
            }
        } catch (t: Throwable) {
            runCatching { dao.deleteProject(projectId) }
            throw t
        }
        return@withLock projectId
    }

    private fun renderDemoVideo(outFile: File, sceneIndex: Int) {
        val preferredMime = pickVideoMime()
        if (preferredMime != MediaFormat.MIMETYPE_VIDEO_AVC) {
            val ok = runCatching { renderWithMime(outFile, sceneIndex, preferredMime) }.isSuccess
            if (ok) return
            // 部分设备虽声明 HEVC 编码器但 640×360 低分辨率不支持，自动回退到 AVC。
            if (outFile.exists()) outFile.delete()
        }
        renderWithMime(outFile, sceneIndex, MediaFormat.MIMETYPE_VIDEO_AVC)
    }

    private fun pickVideoMime(): String = runCatching {
        val hasHevcEncoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any {
            it.isEncoder && it.isHardwareAccelerated &&
                it.supportedTypes.any { type -> type.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) }
        }
        if (hasHevcEncoder) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
    }.getOrDefault(MediaFormat.MIMETYPE_VIDEO_AVC)

    private fun renderWithMime(outFile: File, sceneIndex: Int, mime: String) {
        val format = MediaFormat.createVideoFormat(mime, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, DemoFrameClock.FPS)
            // 仅此离线绘制的无声演示按输出顺序计帧，禁用 B 帧重排。
            if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        if (outFile.exists()) outFile.delete()
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val codec = MediaCodec.createEncoderByType(mime)
            try {
                encodeScenes(codec, format, muxer, sceneIndex)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            muxer.release()
        }
    }

    private fun encodeScenes(codec: MediaCodec, format: MediaFormat, muxer: MediaMuxer, sceneIndex: Int) {
        var trackIndex = -1
        val muxerLifecycle = DemoMuxerLifecycle()
        val bufferInfo = MediaCodec.BufferInfo()
        val clock = DemoFrameClock()
        val frameCount = DemoFrameClock.FRAME_COUNT
        val colors = listOf(
            intArrayOf(0xFF24475C.toInt(), 0xFFE7B87B.toInt()),
            intArrayOf(0xFF5A4034.toInt(), 0xFFD9A566.toInt()),
            intArrayOf(0xFF7A5C45.toInt(), 0xFFE9D5B5.toInt()),
            intArrayOf(0xFF6B4230.toInt(), 0xFFF4E5CC.toInt()),
            intArrayOf(0xFF3C4B57.toInt(), 0xFFD6B58A.toInt())
        )
        val onTrackStarted: (Int) -> Unit = { index ->
            trackIndex = index
            if (muxerLifecycle.attachTrack(index)) {
                muxer.start()
            }
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        try {
            codec.start()
            for (frame in 0 until frameCount) {
                val canvas = surface.lockCanvas(null)
                drawScene(canvas, sceneIndex, frame, frameCount, colors[sceneIndex % colors.size])
                surface.unlockCanvasAndPost(canvas)
                drainEncoder(codec, muxer, bufferInfo, clock, trackIndex, onTrackStarted, endOfStream = false)
            }
            codec.signalEndOfInputStream()
            drainEncoder(codec, muxer, bufferInfo, clock, trackIndex, onTrackStarted, endOfStream = true)
            clock.checkComplete()
            // stop 写入 MP4 尾部索引，失败时不能将半成品移入可复用目录。
            muxer.stop()
        } finally {
            surface.release()
        }
    }

    private fun drawScene(
        canvas: Canvas,
        scene: Int,
        frame: Int,
        total: Int,
        palette: IntArray
    ) {
        val t = frame.toFloat() / total.coerceAtLeast(1)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(palette[0])
        when (scene) {
            0 -> { // 虚构街角建筑、窗户与路灯
                paint.color = Color.rgb(233, 216, 187)
                canvas.drawRect(90f, 100f, 490f, 300f, paint)
                paint.color = Color.rgb(91, 66, 52)
                canvas.drawRect(140f, 150f, 240f, 245f, paint)
                canvas.drawRect(290f, 150f, 430f, 245f, paint)
                paint.color = Color.rgb(239, 190, 110)
                canvas.drawRect(150f, 160f, 230f, 235f, paint)
                canvas.drawRect(300f, 160f, 420f, 235f, paint)
                paint.color = Color.rgb(54, 58, 60)
                canvas.drawRect(535f, 75f, 545f, 310f, paint)
                canvas.drawCircle(540f, 70f, 16f, paint)
            }
            1 -> { // 遮挡转场
                paint.color = Color.rgb(73, 49, 37)
                canvas.drawRect(0f, 0f, 170f + t * 440f, HEIGHT.toFloat(), paint)
                paint.color = Color.rgb(236, 204, 156)
                canvas.drawRect(180f + t * 440f, 130f, 270f + t * 440f, 240f, paint)
            }
            2 -> { // 桌面与杯子中景
                paint.color = Color.rgb(111, 79, 55)
                canvas.drawRect(0f, 210f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
                paint.color = Color.rgb(238, 222, 193)
                canvas.drawCircle(320f, 215f, 105f, paint)
                paint.color = Color.rgb(96, 60, 39)
                canvas.drawCircle(320f, 210f, 48f, paint)
                paint.color = Color.rgb(247, 235, 211)
                canvas.drawCircle(320f, 205f, 34f, paint)
            }
            3 -> { // 咖啡拉花特写
                paint.color = Color.rgb(230, 211, 180)
                canvas.drawCircle(320f, 180f, 150f, paint)
                paint.color = Color.rgb(109, 66, 37)
                canvas.drawCircle(320f, 180f, 122f, paint)
                paint.color = Color.rgb(246, 229, 201)
                canvas.drawCircle(320f, 180f, 105f, paint)
                paint.strokeWidth = 8f
                paint.style = Paint.Style.STROKE
                for (i in 0..4) {
                    canvas.drawArc(245f, 110f + i * 8f, 395f, 250f - i * 8f, 10f, 160f, false, paint)
                }
            }
            else -> { // 口述卡片与波形
                paint.color = Color.rgb(239, 224, 198)
                canvas.drawCircle(320f, 155f, 70f, paint)
                paint.color = Color.rgb(72, 88, 94)
                canvas.drawRect(110f, 255f, 530f, 295f, paint)
                paint.color = Color.rgb(232, 179, 102)
                for (i in 0 until 24) {
                    val amp = 8f + 28f * kotlin.math.abs(kotlin.math.sin((t * 48 + i * 3) * 0.35)).toFloat()
                    canvas.drawRoundRect(145f + i * 15f, 275f - amp / 2, 153f + i * 15f, 275f + amp / 2, 3f, 3f, paint)
                }
            }
        }
        // 始终显示演示标识，避免录屏/导出被误认真实素材。
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(210, 20, 25, 30)
        canvas.drawRect(14f, 14f, 206f, 46f, paint)
        paint.color = Color.WHITE
        paint.textSize = 18f
        canvas.drawText("演示数据 · 程序生成", 24f, 36f, paint)
        paint.color = Color.argb(150, 20, 25, 30)
        val labelRect = Rect(14, HEIGHT - 46, 245, HEIGHT - 14)
        canvas.drawRect(labelRect, paint)
        paint.color = Color.WHITE
        paint.textSize = 14f
        canvas.drawText("镜头 ${scene + 1}/5 · ${(t * 100).roundToInt()}%", 24f, HEIGHT - 24f, paint)
        // 场景标题（R18 窗边自习桌主线），方便在首页 / 剪辑台识别每段生成画面。
        val sceneLabel = SCENE_LABELS.getOrElse(scene) { "" }
        if (sceneLabel.isNotEmpty()) {
            paint.color = Color.argb(150, 20, 25, 30)
            canvas.drawRect(WIDTH - 218f, HEIGHT - 46f, WIDTH - 14f, HEIGHT - 14f, paint)
            paint.color = Color.WHITE
            paint.textSize = 14f
            canvas.drawText(sceneLabel, WIDTH - 208f, HEIGHT - 24f, paint)
        }
    }

    private fun drainEncoder(
        codec: MediaCodec,
        muxer: MediaMuxer,
        info: MediaCodec.BufferInfo,
        clock: DemoFrameClock,
        currentTrackIndex: Int,
        onTrackStarted: (Int) -> Unit,
        endOfStream: Boolean
    ) {
        var track = currentTrackIndex
        var muxerRunning = track >= 0
        var guard = 0
        while (guard++ < 500) {
            val outIndex = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) return
                continue
            }
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat)
                // muxer.start() 统一由 onTrackStarted 回调执行且只执行一次，避免重复启动抛异常。
                onTrackStarted(track)
                muxerRunning = true
                continue
            }
            if (outIndex >= 0) {
                try {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        check(track >= 0 && muxerRunning) { "演示编码未启动视频轨道" }
                        val buffer = checkNotNull(codec.getOutputBuffer(outIndex))
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        info.presentationTimeUs = clock.nextTimeUs()
                        muxer.writeSampleData(track, buffer, info)
                    }
                } finally {
                    codec.releaseOutputBuffer(outIndex, false)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
        check(!endOfStream) { "演示视频编码结束超时" }
    }
}
