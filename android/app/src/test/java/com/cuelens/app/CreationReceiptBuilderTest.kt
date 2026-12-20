package com.cuelens.app

import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.model.ChapterSource
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.model.RedactionEffect
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.receipt.CreationReceiptBuilder
import com.cuelens.app.receipt.CreationReceiptCanonicalJson
import com.cuelens.app.receipt.CreationReceiptFormatter
import com.cuelens.app.receipt.CreationReceiptJson
import com.cuelens.app.receipt.CreationReceiptRequest
import com.cuelens.app.receipt.LinkedExportInfo
import com.cuelens.app.receipt.Mp4MetadataEntry
import com.cuelens.app.receipt.ReceiptDigestStatus
import com.cuelens.app.receipt.ReceiptToolVersion
import com.cuelens.app.transparency.AiEngineKind
import com.cuelens.app.transparency.AiTransparencyBuilder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.util.Locale

class CreationReceiptBuilderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val generatedAt = Instant.parse("2026-12-20T01:39:36Z").toEpochMilli()

    private fun project(
        title: String = "周末探店",
        isDemo: Boolean = false,
        bgm: String = "CAFE_LOFI",
        customBgmPath: String = "",
        customBgmName: String = "",
        customBgmBpm: Int = 0,
        lastPlanEngine: String = "端侧高光曲线+节拍卡点（离线规则）",
        chaptersJson: String = ""
    ) = ProjectEntity(
        id = 7L,
        title = title,
        templateName = "FOOD_EXPLORE",
        userIntent = "记录一家特色小店的探店体验与真实感受",
        createdAt = generatedAt - 86_400_000L,
        updatedAt = generatedAt,
        lastPlanEngine = lastPlanEngine,
        narrativeStyle = "GUIDE",
        bgmTrack = bgm,
        customBgmPath = customBgmPath,
        customBgmName = customBgmName,
        customBgmBpm = customBgmBpm,
        colorLut = "FILM_DAILY",
        blurPasserbyFaces = true,
        aspectRatio = "PORTRAIT_9_16",
        sharingScope = "PUBLIC",
        subtitleStyle = "CINEMA_YELLOW",
        isDemoData = isDemo,
        chaptersJson = chaptersJson
    )

    private fun clip(
        id: Long,
        order: Int,
        path: String,
        durationMs: Long = 4_000L,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1f,
        include: Boolean = true,
        shotType: ShotType = ShotType.WIDE,
        engineTag: String = FrameMetrics.ENGINE_INT8_V2,
        selectionReason: String = "[端侧曲线] 保留高光片段",
        mediaSourceType: String = "CAMERA_VIDEO",
        contributorTag: String = "主机位",
        transitionType: String = "NONE",
        manualRegionsJson: String = ""
    ) = ClipEntity(
        id = id,
        projectId = 7L,
        filePath = path,
        durationMs = durationMs,
        shotType = shotType.name,
        sharpnessScore = 82,
        exposureScore = 76,
        stabilityScore = 80,
        engineTag = engineTag,
        voiceNote = "",
        capturedAt = generatedAt - id * 10_000L,
        timelineOrder = order,
        includeInEdit = include,
        selectionReason = selectionReason,
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        speed = speed,
        transitionType = transitionType,
        mediaSourceType = mediaSourceType,
        contributorTag = contributorTag,
        manualRedactRegionsJson = manualRegionsJson
    )

    private fun tool() = ReceiptToolVersion(
        versionName = "0.11.0-preliminary-enhancements",
        versionCode = 15
    )

    private fun fact(
        id: Long,
        label: String = "人均",
        value: String = "18元",
        verified: Boolean = false,
        conflictState: String = "NONE",
        category: String = "PRICE",
        sourceType: String = FactSourceTypes.VOICE,
        conflictVoice: String = "",
        conflictVisual: String = "",
        conflictReason: String = ""
    ) = FactCheckEntity(
        id = id,
        projectId = 7L,
        category = category,
        label = label,
        valueText = value,
        verified = verified,
        sourceClipId = 1L,
        sourceType = sourceType,
        conflictState = conflictState,
        conflictVoiceValue = conflictVoice,
        conflictVisualValue = conflictVisual,
        conflictReason = conflictReason
    )

    private fun baseRequest(
        project: ProjectEntity = project(),
        clips: List<ClipEntity>,
        facts: List<FactCheckEntity> = emptyList(),
        motions: List<MotionOverlayEntity> = emptyList(),
        sfx: List<SfxEventEntity> = emptyList(),
        cues: List<SubtitleCueEntity> = emptyList(),
        telemetry: List<TelemetryRecordEntity> = emptyList(),
        hasValidKey: Boolean = false,
        cloudModel: String = "glm-4v-flash",
        aiDisclosureEnabled: Boolean = true,
        chapters: List<StoryChapter> = emptyList(),
        chapterEngineLabel: String = "",
        exportedVideoPath: String? = null,
        linkedExport: LinkedExportInfo? = null,
        generatedAtMs: Long = generatedAt
    ) = CreationReceiptRequest(
        project = project,
        clips = clips,
        facts = facts,
        motions = motions,
        sfx = sfx,
        cues = cues,
        telemetry = telemetry,
        hasValidKey = hasValidKey,
        cloudModel = cloudModel,
        aiDisclosureEnabled = aiDisclosureEnabled,
        chapters = chapters,
        chapterEngineLabel = chapterEngineLabel,
        tool = tool(),
        generatedAtMs = generatedAtMs,
        exportedVideoPath = exportedVideoPath,
        linkedExport = linkedExport
    )

    private fun write(name: String, content: String): File = tmp.newFile(name).apply { writeText(content, Charsets.UTF_8) }

    private fun withAllFormats(receipt: com.cuelens.app.receipt.CreationReceipt): Map<String, String> = mapOf(
        "json" to CreationReceiptJson.formatJson(receipt),
        "txt" to CreationReceiptFormatter.formatPlainText(receipt),
        "md" to CreationReceiptFormatter.formatMarkdown(receipt),
        "html" to CreationReceiptFormatter.formatPrintableHtml(receipt)
    )

    // ---------------------------------------------------------------------
    // 哈希 / 文件摘要
    // ---------------------------------------------------------------------

    @Test
    fun `sha256 matches known vectors and streams files`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", CreationReceiptBuilder.sha256Hex("abc"))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", CreationReceiptBuilder.sha256Hex(""))

        val file = write("sample.mp4", "abc")
        val digest = CreationReceiptBuilder.digestFile(file.absolutePath)
        assertEquals("sample.mp4", digest.fileName)
        assertEquals(3L, digest.sizeBytes)
        assertEquals(ReceiptDigestStatus.HASHED, digest.status)
        assertEquals(CreationReceiptBuilder.sha256Hex("abc"), digest.sha256)
        assertTrue(digest.hasHash)
        assertFalse(digest.fileName.contains(file.parentFile?.absolutePath.orEmpty()))
    }

    @Test
    fun `missing unreadable and blank files are reported without fake hashes`() {
        val missing = CreationReceiptBuilder.digestFile(File(tmp.root, "nope.mp4").absolutePath)
        assertEquals("nope.mp4", missing.fileName)
        assertEquals(ReceiptDigestStatus.MISSING, missing.status)
        assertNull(missing.sha256)
        assertFalse(missing.hasHash)

        val blank = CreationReceiptBuilder.digestFile("")
        assertEquals(ReceiptDigestStatus.MISSING, blank.status)
        assertNull(blank.sha256)

        val dir = tmp.newFolder("a-directory")
        val unreadable = CreationReceiptBuilder.digestFile(dir.absolutePath)
        assertEquals(ReceiptDigestStatus.UNREADABLE, unreadable.status)
        assertEquals("a-directory", unreadable.fileName)
        assertNull(unreadable.sha256)
    }

    // ---------------------------------------------------------------------
    // 回执编号 / 指纹确定性
    // ---------------------------------------------------------------------

    @Test
    fun `receipt no format is deterministic and changes with timeline or variant`() {
        val p = project()
        val clips = listOf(clip(1L, 0, "/tmp/a.mp4"), clip(2L, 1, "/tmp/b.mp4"))
        val no = CreationReceiptBuilder.issueReceiptNo(p, clips, generatedAt, "SINGLE_PORTRAIT_9_16")
        assertTrue(CreationReceiptBuilder.isValidReceiptNo(no))
        assertTrue(no.startsWith("CLR-20261220-"))
        assertEquals(no, CreationReceiptBuilder.issueReceiptNo(p, clips.reversed(), generatedAt, "SINGLE_PORTRAIT_9_16"))

        assertNotEquals(no, CreationReceiptBuilder.issueReceiptNo(p, clips, generatedAt + 1L, "SINGLE_PORTRAIT_9_16"))
        assertNotEquals(no, CreationReceiptBuilder.issueReceiptNo(p, clips, generatedAt, "BATCH_16x9"))
        assertNotEquals(
            no,
            CreationReceiptBuilder.issueReceiptNo(p, listOf(clips[0], clips[1].copy(trimEndMs = 2_000L)), generatedAt, "SINGLE_PORTRAIT_9_16")
        )
        assertFalse(CreationReceiptBuilder.isValidReceiptNo("CLR-20261220-123"))
        assertFalse(CreationReceiptBuilder.isValidReceiptNo("clr-20261220-ABCDEF123456"))
    }

    @Test
    fun `canonical json sorts keys recursively and escapes safely`() {
        val first = JSONObject()
            .put("b", 1)
            .put("a", JSONObject().put("z", true).put("y", "中文\"\\\n"))
            .put("arr", org.json.JSONArray().put(3).put("x"))
        val second = JSONObject()
            .put("arr", org.json.JSONArray().put(3).put("x"))
            .put("a", JSONObject().put("y", "中文\"\\\n").put("z", true))
            .put("b", 1)
        val canonical = CreationReceiptCanonicalJson.canonical(first)
        assertEquals(canonical, CreationReceiptCanonicalJson.canonical(second))
        assertEquals("{\"a\":{\"y\":\"中文\\\"\\\\\\n\",\"z\":true},\"arr\":[3,\"x\"],\"b\":1}", canonical)
        assertFalse(canonical.contains(": "))
        // 经过非规范 JSON 解析后再次规范化，结果一致
        val reparsed = JSONObject(CreationReceiptCanonicalJson.pretty(first))
        assertEquals(canonical, CreationReceiptCanonicalJson.canonical(reparsed))
    }

    // ---------------------------------------------------------------------
    // 构建：项目 / 成片 / 源素材 / 成片摘要
    // ---------------------------------------------------------------------

    @Test
    fun `assemble builds complete receipt with real source and exported video digests`() {
        val srcA = write("clip_a.mp4", "alpha-video-bytes")
        val srcB = write("clip_b.mp4", "beta-video-bytes")
        val srcExcluded = write("clip_excluded.mp4", "excluded")
        val finalVideo = write("final_cut.mp4", "final-rendered-video")

        val clips = listOf(
            clip(1L, 1, srcB.absolutePath, durationMs = 6_000L, trimStartMs = 1_000L, trimEndMs = 4_000L, speed = 1.5f, shotType = ShotType.CLOSE_UP),
            clip(2L, 0, srcA.absolutePath, durationMs = 4_000L, trimEndMs = 2_000L, shotType = ShotType.WIDE, mediaSourceType = "GALLERY_VIDEO"),
            clip(3L, 2, srcExcluded.absolutePath, include = false)
        )
        val request = baseRequest(
            clips = clips,
            cues = listOf(
                SubtitleCueEntity(id = 1L, projectId = 7L, clipId = 1L, startMs = 0L, endMs = 1_500L, textZh = "好吃", textEn = "Yummy"),
                SubtitleCueEntity(id = 2L, projectId = 7L, clipId = 3L, startMs = 0L, endMs = 1_000L, textZh = "被剪掉", textEn = "Cut")
            ),
            exportedVideoPath = finalVideo.absolutePath
        )
        val receipt = CreationReceiptBuilder.assemble(request)

        assertTrue(CreationReceiptBuilder.isValidReceiptNo(receipt.receiptNo))
        assertEquals(64, receipt.contentHash.length)
        assertEquals("2026-12-20T01:39:36Z", receipt.generatedAtIso)
        assertEquals("0.11.0-preliminary-enhancements", receipt.tool.versionName)
        assertEquals(15, receipt.tool.versionCode)
        assertEquals(CreationReceiptBuilder.RECEIPT_SCHEMA_ID, receipt.tool.receiptSchema)

        // 项目摘要
        assertEquals("周末探店", receipt.project.title)
        assertEquals("美食探店", receipt.project.templateLabel)
        assertEquals("种草攻略", receipt.project.narrativeStyleLabel)
        assertFalse(receipt.project.isDemoData)

        // 源素材清单：仅启用片段、按时间线顺序，SHA-256 为整文件真实哈希
        assertEquals(2, receipt.sources.size)
        val first = receipt.sources[0]
        assertEquals(1, first.index)
        assertEquals(2L, first.clipId)
        assertEquals("clip_a.mp4", first.fileName)
        assertEquals(4_000L, first.durationMs)
        assertEquals(0L, first.trimStartMs)
        assertEquals(2_000L, first.trimEndMs)
        assertEquals(2_000L, first.timelineDurationMs)
        assertEquals("1.00x", first.speedLabel)
        assertEquals(CreationReceiptBuilder.sha256Hex("alpha-video-bytes"), first.sha256)
        assertEquals(ReceiptDigestStatus.HASHED, first.hashStatus)
        assertEquals("相册导入", first.materialSource)
        assertEquals("远景/环境", first.shotTypeLabel)

        val second = receipt.sources[1]
        assertEquals(2, second.index)
        assertEquals("clip_b.mp4", second.fileName)
        assertEquals(1_000L, second.trimStartMs)
        assertEquals(4_000L, second.trimEndMs)
        assertEquals(2_000L, second.timelineDurationMs) // 3000ms / 1.5x
        assertEquals("1.50x", second.speedLabel)
        assertEquals(CreationReceiptBuilder.sha256Hex("beta-video-bytes"), second.sha256)
        assertEquals("现场实拍", second.materialSource)
        assertEquals("特写/细节", second.shotTypeLabel)

        // 成片摘要
        assertEquals(4_000L, receipt.finalCut.durationMs)
        assertEquals(2, receipt.finalCut.includedClipCount)
        assertEquals(1, receipt.finalCut.excludedClipCount)
        assertEquals("竖屏 9:16", receipt.finalCut.aspectRatioLabel)
        assertEquals("1080×1920", receipt.finalCut.resolutionLabel)
        assertEquals("胶片日常", receipt.finalCut.colorLutLabel)
        assertEquals("电影黄字", receipt.finalCut.subtitleStyleLabel)
        assertEquals(1, receipt.finalCut.subtitleCueCount) // 被剪掉片段的字幕不计入成片
        assertEquals(1, receipt.finalCut.subtitleClipCount)
        assertTrue(receipt.finalCut.passerbyBlurEnabled)
        assertTrue(receipt.finalCut.aiBadgeBurned)

        // 成片文件摘要
        val ev = receipt.finalCut.exportedVideo
        assertTrue(ev.exported)
        assertEquals("final_cut.mp4", ev.digest.fileName)
        assertEquals(CreationReceiptBuilder.sha256Hex("final-rendered-video"), ev.digest.sha256)
        assertEquals("final-rendered-video".length.toLong(), ev.digest.sizeBytes)
        assertNull(ev.linkedReceiptNo)

        // 无 MP4 关联记录：如实标注未写入
        assertFalse(receipt.mp4Metadata.embedded)
        assertEquals(receipt.receiptNo, receipt.mp4Metadata.receiptNo)
        assertTrue(receipt.mp4Metadata.entries.isEmpty())
        assertTrue(receipt.mp4Metadata.note.startsWith("未写入"))
        assertTrue(receipt.limitations.any { it.contains("没有可核验的 MP4 回执元数据记录") })
    }

    @Test
    fun `sources list uses included clips only and never leaks local paths`() {
        val src = write("source_secret_name.mp4", "secret-bytes")
        val excluded = write("excluded_name.mp4", "excluded")
        val final = write("final_name.mp4", "final")
        val request = baseRequest(
            clips = listOf(
                clip(1L, 0, src.absolutePath),
                clip(2L, 1, excluded.absolutePath, include = false)
            ),
            exportedVideoPath = final.absolutePath
        )
        val receipt = CreationReceiptBuilder.assemble(request)
        assertEquals(1, receipt.sources.size)
        assertEquals("source_secret_name.mp4", receipt.sources[0].fileName)

        val rootPath = tmp.root.absolutePath
        val rootForward = rootPath.replace('\\', '/')
        withAllFormats(receipt).forEach { (format, text) ->
            assertFalse("$format 不应包含本机目录（反斜杠）", text.contains(rootPath))
            assertFalse("$format 不应包含本机目录（正斜杠）", text.contains(rootForward))
            assertFalse("$format 不应包含被剪掉素材文件名", text.contains("excluded_name.mp4"))
            assertTrue("$format 应包含回执编号", text.contains(receipt.receiptNo))
            assertTrue("$format 应包含内容摘要哈希", text.contains(receipt.contentHash))
            assertTrue("$format 应包含源素材哈希", text.contains(CreationReceiptBuilder.sha256Hex("secret-bytes")))
        }
    }

    @Test
    fun `duplicate source file is listed per segment with the same real hash`() {
        val src = write("reused.mp4", "reused-bytes")
        val clips = listOf(
            clip(1L, 0, src.absolutePath, trimEndMs = 2_000L),
            clip(2L, 1, src.absolutePath, trimStartMs = 2_000L, trimEndMs = 4_000L)
        )
        val receipt = CreationReceiptBuilder.assemble(baseRequest(clips = clips))
        assertEquals(2, receipt.sources.size)
        assertEquals(receipt.sources[0].sha256, receipt.sources[1].sha256)
        assertEquals(CreationReceiptBuilder.sha256Hex("reused-bytes"), receipt.sources[0].sha256)
        assertEquals(2_000L, receipt.sources[0].timelineDurationMs)
        assertEquals(2_000L, receipt.sources[1].timelineDurationMs)
    }

    @Test
    fun `exported video missing or not exported is reported honestly`() {
        val src = write("src.mp4", "src")
        val clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L))

        val missingPath = File(tmp.root, "gone.mp4").absolutePath
        val missingReceipt = CreationReceiptBuilder.assemble(baseRequest(clips = clips, exportedVideoPath = missingPath))
        val evMissing = missingReceipt.finalCut.exportedVideo
        assertTrue(evMissing.exported)
        assertEquals(ReceiptDigestStatus.MISSING, evMissing.digest.status)
        assertNull(evMissing.digest.sha256)
        assertFalse(evMissing.digest.hasHash)
        val missingJson = JSONObject(CreationReceiptJson.formatJson(missingReceipt))
        val exportedJson = missingJson.getJSONObject("content").getJSONObject("finalCut").getJSONObject("exportedVideo")
        assertTrue(exportedJson.isNull("sha256"))
        assertEquals("MISSING", exportedJson.getString("status"))
        assertTrue(CreationReceiptFormatter.formatPlainText(missingReceipt).contains("SHA-256：不可用（文件缺失"))

        val notExported = CreationReceiptBuilder.assemble(baseRequest(clips = clips, exportedVideoPath = null))
        val evNone = notExported.finalCut.exportedVideo
        assertFalse(evNone.exported)
        assertEquals(ReceiptDigestStatus.NOT_EXPORTED, evNone.digest.status)
        assertNull(evNone.digest.sha256)
        val txt = CreationReceiptFormatter.formatPlainText(notExported)
        assertTrue(txt.contains("尚未导出成片"))
        assertTrue(notExported.limitations.any { it.contains("尚未导出成片") })
        assertTrue(notExported.mp4Metadata.note.startsWith("未写入：尚未导出成片"))
    }

    @Test
    fun `demo project and blank clip path are labelled without fabricated hashes`() {
        val clips = listOf(
            clip(
                1L, 0, "",
                engineTag = "程序生成演示素材",
                selectionReason = "演示数据"
            )
        )
        val receipt = CreationReceiptBuilder.assemble(
            baseRequest(
                project = project(title = "演示数据 · 街角咖啡小店", isDemo = true).copy(aspectRatio = "ORIGINAL"),
                clips = clips
            )
        )
        assertEquals("原画幅", receipt.finalCut.aspectRatioLabel)
        assertEquals("按源素材比例", receipt.finalCut.resolutionLabel)
        assertEquals(1, receipt.sources.size)
        assertEquals("（未记录源文件）", receipt.sources[0].fileName)
        assertEquals(ReceiptDigestStatus.MISSING, receipt.sources[0].hashStatus)
        assertNull(receipt.sources[0].sha256)
        assertEquals("演示素材", receipt.sources[0].materialSource)
        assertTrue(receipt.sources[0].demoSource)
        assertTrue(receipt.limitations.first().contains("演示数据"))
        val txt = CreationReceiptFormatter.formatPlainText(receipt)
        assertTrue(txt.contains("含演示数据（程序生成素材，非真实拍摄）"))
        assertTrue(txt.contains("SHA-256：不可用（文件缺失"))
        assertFalse(txt.contains("demoSource"))
    }

    @Test
    fun `subtitle motions sfx and manual redaction summaries only count included clips`() {
        val src = write("src.mp4", "src")
        val regions = ManualRedactionCodec.encode(
            listOf(
                ManualRedactionRegion(
                    id = "r1",
                    leftNorm = 0.1f,
                    topNorm = 0.1f,
                    rightNorm = 0.3f,
                    bottomNorm = 0.3f,
                    effect = RedactionEffect.MOSAIC,
                    startMs = 0L,
                    endMs = 1_000L
                )
            )
        )
        val clips = listOf(
            clip(1L, 0, src.absolutePath, manualRegionsJson = regions),
            clip(2L, 1, src.absolutePath, include = false, manualRegionsJson = regions)
        )
        val request = baseRequest(
            clips = clips,
            cues = listOf(SubtitleCueEntity(id = 1L, projectId = 7L, clipId = 1L, startMs = 0, endMs = 1000, textZh = "a")),
            motions = listOf(
                MotionOverlayEntity(id = 1L, projectId = 7L, clipId = 1L, motionType = "TITLE_POP", title = "标题"),
                MotionOverlayEntity(id = 2L, projectId = 7L, clipId = 2L, motionType = "TITLE_POP", title = "被剪")
            ),
            sfx = listOf(
                SfxEventEntity(id = 1L, projectId = 7L, clipId = 1L, sfxType = "POP"),
                SfxEventEntity(id = 2L, projectId = 7L, clipId = 2L, sfxType = "POP")
            )
        )
        val receipt = CreationReceiptBuilder.assemble(request)
        assertEquals(1, receipt.finalCut.motionCount)
        assertEquals(1, receipt.finalCut.sfxCount)
        assertEquals(1, receipt.finalCut.subtitleCueCount)
        assertEquals(1, receipt.finalCut.manualRedactionClipCount)
    }

    // ---------------------------------------------------------------------
    // JSON 与核验
    // ---------------------------------------------------------------------

    @Test
    fun `receipt json verifies and tampering with any field is detected`() {
        val src = write("s.mp4", "source")
        val final = write("f.mp4", "final")
        val receipt = CreationReceiptBuilder.assemble(
            baseRequest(
                clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L)),
                facts = listOf(fact(1L, verified = true)),
                exportedVideoPath = final.absolutePath
            )
        )
        val json = CreationReceiptJson.formatJson(receipt)
        val root = JSONObject(json)
        assertEquals(CreationReceiptBuilder.RECEIPT_SCHEMA, root.getString("schema"))
        assertEquals(CreationReceiptBuilder.RECEIPT_SCHEMA_VERSION, root.getInt("schemaVersion"))
        assertEquals(receipt.receiptNo, root.getString("receiptNo"))
        assertEquals(receipt.contentHash, root.getString("contentHash"))
        assertEquals("SHA-256", root.getString("hashAlgorithm"))
        assertEquals(receipt.generatedAtIso, root.getString("generatedAt"))
        assertEquals(receipt.receiptNo, root.getJSONObject("content").getString("receiptNo"))
        assertEquals(receipt.contentHash, CreationReceiptJson.computeContentHash(root.getJSONObject("content")))

        val ok = CreationReceiptJson.verifyReceiptJson(json)
        assertTrue(ok.valid)
        assertTrue(ok.errors.isEmpty())
        assertEquals(receipt.contentHash, ok.computedHash)
        assertEquals(receipt.contentHash, ok.declaredHash)

        // 篡改内容字段
        val tamperedTitle = json.replace("周末探店", "被改过的标题")
        val titleResult = CreationReceiptJson.verifyReceiptJson(tamperedTitle)
        assertFalse(titleResult.valid)
        assertNotEquals(titleResult.declaredHash, titleResult.computedHash)
        assertTrue(titleResult.errors.any { it.contains("contentHash") })

        // 篡改外层 contentHash
        val badHash = json.replaceFirst(receipt.contentHash, "0".repeat(64))
        assertFalse(CreationReceiptJson.verifyReceiptJson(badHash).valid)

        // 篡改外层 receiptNo（内容不变）
        val topNoTampered = json.replaceFirst("\"receiptNo\": \"${receipt.receiptNo}\"", "\"receiptNo\": \"CLR-20261220-000000000000\"")
        val topResult = CreationReceiptJson.verifyReceiptJson(topNoTampered)
        assertFalse(topResult.valid)
        assertTrue(topResult.errors.any { it.contains("外层 receiptNo") })

        // 同时篡改内外 receiptNo：哈希也不匹配
        val bothNo = json.replace(receipt.receiptNo, "CLR-20261220-000000000000")
        val bothResult = CreationReceiptJson.verifyReceiptJson(bothNo)
        assertFalse(bothResult.valid)
        assertTrue(bothResult.errors.any { it.contains("contentHash") })

        // 非法 JSON
        assertFalse(CreationReceiptJson.verifyReceiptJson("{not-json").valid)
        assertFalse(CreationReceiptJson.verifyReceiptJson("{}").valid)
    }

    @Test
    fun `content hash is deterministic and changes with key receipt fields`() {
        val src = write("s.mp4", "source")
        val clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L))
        val first = CreationReceiptBuilder.assemble(baseRequest(clips = clips))
        val second = CreationReceiptBuilder.assemble(baseRequest(clips = clips))
        assertEquals(first.contentHash, second.contentHash)
        assertEquals(first.receiptNo, second.receiptNo)
        assertEquals(CreationReceiptJson.canonicalContentJson(first), CreationReceiptJson.canonicalContentJson(second))

        val otherTitle = CreationReceiptBuilder.assemble(baseRequest(project = project(title = "另一家店"), clips = clips))
        val otherFact = CreationReceiptBuilder.assemble(baseRequest(clips = clips, facts = listOf(fact(1L, verified = true))))
        val otherTool = CreationReceiptBuilder.assemble(baseRequest(clips = clips).copy(tool = tool().copy(versionCode = 16)))
        val otherTime = CreationReceiptBuilder.assemble(baseRequest(clips = clips, generatedAtMs = generatedAt + 1_000L))
        val otherTrim = CreationReceiptBuilder.assemble(baseRequest(clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 3_000L))))
        listOf(otherTitle, otherFact, otherTool, otherTime, otherTrim).forEach {
            assertNotEquals(first.contentHash, it.contentHash)
        }
    }

    @Test
    fun `pretty json reparses to the same canonical content`() {
        val src = write("s.mp4", "source")
        val receipt = CreationReceiptBuilder.assemble(baseRequest(clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L))))
        val pretty = CreationReceiptJson.formatJson(receipt)
        val parsedContent = JSONObject(pretty).getJSONObject("content")
        assertEquals(CreationReceiptJson.canonicalContentJson(receipt), CreationReceiptCanonicalJson.canonical(parsedContent))
        assertEquals(64, CreationReceiptBuilder.sha256Hex(CreationReceiptJson.canonicalContentJson(receipt)).length)
        assertEquals(receipt.contentHash, CreationReceiptJson.computeContentHash(parsedContent))
        assertTrue(pretty.endsWith("\n"))
        assertTrue(pretty.contains("\n  \"contentHash\":"))
    }

    // ---------------------------------------------------------------------
    // AI 参与 / 声明 / 数据流
    // ---------------------------------------------------------------------

    @Test
    fun `ai participation reuses real transparency engine labels and summaries`() {
        val src = write("s.mp4", "source")
        val clips = listOf(
            clip(1L, 0, src.absolutePath, trimEndMs = 2_000L, selectionReason = "[端侧曲线] 截取画质最高光片段"),
            clip(2L, 1, src.absolutePath, trimEndMs = 2_000L, include = false, selectionReason = "[端侧曲线] 清晰度偏低自动剔除")
        )
        val cues = listOf(SubtitleCueEntity(id = 1L, projectId = 7L, clipId = 1L, startMs = 0, endMs = 1000, textZh = "你好", textEn = "Hello"))
        val request = baseRequest(clips = clips, cues = cues, aiDisclosureEnabled = true)
        val report = AiTransparencyBuilder.build(
            project = request.project,
            clips = request.clips,
            facts = request.facts,
            motions = request.motions,
            sfx = request.sfx,
            cues = request.cues,
            telemetry = request.telemetry,
            hasValidKey = request.hasValidKey,
            cloudModel = request.cloudModel,
            aiDisclosureEnabled = request.aiDisclosureEnabled
        )
        val receipt = CreationReceiptBuilder.assemble(request)

        assertEquals(report.engineSummary, receipt.aiParticipation.engineLabels)
        assertEquals(report.lastPlanEngine, receipt.aiParticipation.lastPlanEngine)
        assertEquals(report.aiAdaptationSummary, receipt.aiParticipation.adaptationSummary)
        assertEquals(report.aiDisclosureLabel, receipt.aiParticipation.declaration.label)
        assertEquals(report.bgmSourceLabel, receipt.bgm.sourceLabel)
        assertEquals(report.notes, receipt.aiParticipation.notes)
        assertEquals(report.cloudSummary, receipt.aiParticipation.cloud.summary)
        assertEquals(report.anyCloudUpload, receipt.aiParticipation.cloud.anyCloudUpload)
        assertEquals(report.hasCloudKey, receipt.aiParticipation.cloud.hasCloudKey)
        assertEquals(report.dataFlowItems.size, receipt.aiParticipation.cloud.dataFlows.size)
        assertEquals(
            report.dataFlowItems.map { it.kind to it.status.leavesDevice },
            receipt.aiParticipation.cloud.dataFlows.map { it.kind to it.leavesDevice }
        )
        // 参与环节只列成片启用片段，且引擎 / 改编文案与透明度面板一致
        val includedReport = report.clipItems.filter { it.included }
        assertEquals(includedReport.map { it.orderIndex to it.title }, receipt.aiParticipation.processes.map { it.orderIndex to it.title })
        assertEquals(includedReport.first().engines, receipt.aiParticipation.processes.first().engines)
        assertEquals(includedReport.first().adaptations, receipt.aiParticipation.processes.first().adaptations)

        assertTrue(receipt.aiParticipation.declaration.enabled)
        assertTrue(receipt.aiParticipation.declaration.label.contains("已开启"))
        assertTrue(receipt.aiParticipation.engineLabels.contains(AiEngineKind.OFFLINE_RULE_ORCHESTRATION.displayName))
        assertTrue(receipt.aiParticipation.engineLabels.contains(AiEngineKind.EDGE_INT8_MODEL.displayName))
        assertTrue(receipt.aiParticipation.adaptationSummary.any { it.contains("字幕") })
        assertFalse(receipt.aiParticipation.cloud.anyCloudUpload)

        val json = JSONObject(CreationReceiptJson.formatJson(receipt)).getJSONObject("content").getJSONObject("aiParticipation")
        assertEquals(report.engineSummary, (0 until json.getJSONArray("engineLabels").length()).map { json.getJSONArray("engineLabels").getString(it) })
        assertEquals("端侧高光曲线+节拍卡点（离线规则）", json.getString("lastPlanEngine"))
    }

    @Test
    fun `ai disclosure off and cloud telemetry upload are reported truthfully`() {
        val src = write("s.mp4", "source")
        val clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L, selectionReason = "保留开场"))
        val telemetry = listOf(
            TelemetryRecordEntity(
                id = 1L,
                projectId = 7L,
                taskType = AiTransparencyBuilder.TASK_AI_VISION_AGENT,
                engineLabel = "AI 视觉 Tool-Calling (glm-4v-flash)",
                rawVideoBytes = 10_000L,
                cloudPayloadBytes = 80_000L,
                edgeLatencyMs = 10L,
                cloudLatencyMs = 200L,
                toolStepsCount = 3
            )
        )
        val receipt = CreationReceiptBuilder.assemble(
            baseRequest(
                project = project(lastPlanEngine = "AI 视觉 Tool-Calling (glm-4v-flash)"),
                clips = clips,
                telemetry = telemetry,
                hasValidKey = true,
                aiDisclosureEnabled = false
            )
        )
        assertFalse(receipt.aiParticipation.declaration.enabled)
        assertTrue(receipt.aiParticipation.declaration.label.contains("已关闭"))
        assertTrue(receipt.aiParticipation.cloud.anyCloudUpload)
        assertTrue(receipt.aiParticipation.cloud.hasCloudKey)
        assertEquals("glm-4v-flash", receipt.aiParticipation.cloud.cloudModelLabel)
        assertTrue(receipt.aiParticipation.cloud.summary.startsWith("本项目曾有数据上传云端"))
        assertTrue(receipt.aiParticipation.engineLabels.contains(AiEngineKind.CLOUD_VLM.displayName))
        assertTrue(receipt.aiParticipation.cloud.dataFlows.any { it.leavesDevice })
        assertFalse(receipt.finalCut.aiBadgeBurned)
        assertTrue(CreationReceiptFormatter.formatPlainText(receipt).contains("离开设备的数据流："))
    }

    // ---------------------------------------------------------------------
    // 事实核对
    // ---------------------------------------------------------------------

    @Test
    fun `facts are split by effective verification including pending and undetermined conflicts`() {
        val src = write("s.mp4", "source")
        val facts = listOf(
            fact(1L, label = "人均", value = "18元", verified = true, conflictState = "NONE"),
            fact(2L, label = "店名", value = "老街咖啡馆", verified = true, conflictState = "CONSISTENT", category = "PLACE", conflictVisual = "老街咖啡", conflictReason = "名称主体一致：口述「老街咖啡馆」≈ 画面「老街咖啡」"),
            fact(3L, label = "人均", value = "18元", verified = true, conflictState = "PENDING", conflictVoice = "18元", conflictVisual = "28元", conflictReason = "价格数值不一致：口述 18 元 ≠ 画面 28 元"),
            fact(4L, label = "营业时间", value = "9:00-22:00", verified = false, conflictState = "UNDETERMINED", category = "TIME", conflictReason = "时间范围不一致"),
            fact(5L, label = "招牌菜", value = "拿铁", verified = false, conflictState = "UNSUPPORTED", category = "OTHER", conflictReason = "描述性事实不做自动冲突判定"),
            fact(6L, label = "画面识别信息", value = "9:00-22:00", verified = true, conflictState = "NONE", category = "TIME", sourceType = FactSourceTypes.VISUAL_OCR)
        )
        val receipt = CreationReceiptBuilder.assemble(baseRequest(clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L)), facts = facts))

        assertEquals(6, receipt.facts.totalCount)
        assertEquals(3, receipt.facts.verifiedCount)
        assertEquals(3, receipt.facts.unverifiedCount)
        assertEquals("事实核对：已核对 3 / 共 6 条（未核对 3 条）", receipt.facts.summary)
        assertEquals(listOf(1L, 2L, 6L), receipt.facts.verified.map { it.id })
        assertEquals(listOf(3L, 4L, 5L), receipt.facts.unverified.map { it.id })
        assertEquals("已核对", receipt.facts.verified[0].statusLabel)
        assertEquals("与画面一致", receipt.facts.verified[1].conflictStateLabel)
        assertTrue(receipt.facts.verified[1].note.contains("名称主体一致"))
        assertEquals("画面识别（OCR）", receipt.facts.verified[2].sourceTypeLabel)

        val pending = receipt.facts.unverified[0]
        assertEquals("待裁决（不计为已核对）", pending.statusLabel)
        assertEquals("PENDING", pending.conflictState)
        assertEquals("口述与画面不一致", pending.conflictStateLabel)
        assertTrue(pending.note.contains("18 元 ≠ 画面 28 元"))
        assertEquals("无法判断（不计为已核对）", receipt.facts.unverified[1].statusLabel)
        assertEquals("待核对", receipt.facts.unverified[2].statusLabel)

        val contentFacts = JSONObject(CreationReceiptJson.formatJson(receipt)).getJSONObject("content").getJSONObject("facts")
        assertEquals(3, contentFacts.getInt("verifiedCount"))
        assertEquals(3, contentFacts.getJSONArray("verified").length())
        assertEquals(3, contentFacts.getJSONArray("unverified").length())
        val txt = CreationReceiptFormatter.formatPlainText(receipt)
        assertTrue(txt.contains("待裁决（不计为已核对）"))
        assertTrue(txt.contains("无法判断（不计为已核对）"))
        assertTrue(txt.contains("画面核对：口述与画面不一致"))
    }

    @Test
    fun `empty facts and empty sources have explicit honest summaries`() {
        val receipt = CreationReceiptBuilder.assemble(baseRequest(clips = emptyList()))
        assertEquals(0, receipt.facts.totalCount)
        assertEquals(0, receipt.facts.verifiedCount)
        assertEquals("事实核对：共 0 条（本项目暂无事实项）", receipt.facts.summary)
        assertTrue(receipt.sources.isEmpty())
        assertEquals("本项目暂无启用素材", receipt.materialSourceLabel)
        assertEquals(0L, receipt.finalCut.durationMs)
        val txt = CreationReceiptFormatter.formatPlainText(receipt)
        assertTrue(txt.contains("（无启用素材）"))
        assertTrue(txt.contains("（暂无已核对事实）"))
        assertTrue(txt.contains("（暂无未核对事实）"))
        assertTrue(CreationReceiptJson.verifyReceiptJson(CreationReceiptJson.formatJson(receipt)).valid)
    }

    // ---------------------------------------------------------------------
    // 章节 / 配乐 / 来源
    // ---------------------------------------------------------------------

    @Test
    fun `chapters include timestamps sources and fallback decoding from project json`() {
        val src = write("s.mp4", "source")
        val chapters = listOf(
            StoryChapter(id = "c1", title = "街角门头", startMs = 0L, endMs = 7_000L, clipIds = listOf(1L), source = ChapterSource.EDGE_RULE, reason = "开场环境"),
            StoryChapter(id = "c2", title = "拉花特写", startMs = 7_000L, endMs = 12_300L, clipIds = listOf(1L, 2L), source = ChapterSource.MANUAL, reason = "用户手动调整边界")
        )
        val clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L))
        val receipt = CreationReceiptBuilder.assemble(
            baseRequest(clips = clips, chapters = chapters, chapterEngineLabel = "端侧章节规则 v1")
        )
        assertEquals(2, receipt.chapters.items.size)
        assertEquals("端侧章节规则 v1 · 端侧规则（离线） ×1、手动编辑 ×1", receipt.chapters.sourceLabel)
        val first = receipt.chapters.items[0]
        assertEquals(1, first.index)
        assertEquals("街角门头", first.title)
        assertEquals("00:00–00:07", first.rangeLabel)
        assertEquals(7_000L, first.durationMs)
        assertEquals("端侧规则（离线）", first.sourceLabel)
        assertEquals("开场环境", first.reason)
        assertEquals("00:07–00:12", receipt.chapters.items[1].rangeLabel)
        assertEquals("手动编辑", receipt.chapters.items[1].sourceLabel)
        assertEquals(2, receipt.chapters.items[1].clipCount)

        val txt = CreationReceiptFormatter.formatPlainText(receipt)
        assertTrue(txt.contains("01 00:00–00:07 街角门头"))
        assertTrue(txt.contains("02 00:07–00:12 拉花特写"))
        val md = CreationReceiptFormatter.formatMarkdown(receipt)
        assertTrue(md.contains("| 1 | 00:00–00:07 | 街角门头 |"))
        val html = CreationReceiptFormatter.formatPrintableHtml(receipt)
        assertTrue(html.contains("00:07–00:12"))

        // 未显式传入章节时从 project.chaptersJson 解码
        val encodedProject = project(chaptersJson = ChapterCodec.encode(chapters, engineLabel = "端侧章节规则 v1"))
        val fallback = CreationReceiptBuilder.assemble(baseRequest(project = encodedProject, clips = clips))
        assertEquals(2, fallback.chapters.items.size)
        assertEquals("端侧章节规则 v1 · 端侧规则（离线） ×1、手动编辑 ×1", fallback.chapters.sourceLabel)

        // 无章节时如实说明
        val none = CreationReceiptBuilder.assemble(baseRequest(clips = clips))
        assertTrue(none.chapters.items.isEmpty())
        assertEquals("尚未生成章节", none.chapters.sourceLabel)
        assertTrue(CreationReceiptFormatter.formatPlainText(none).contains("尚未生成章节"))
    }

    @Test
    fun `bgm source license and display are honest for builtin custom and none`() {
        val src = write("s.mp4", "source")
        val clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L))

        val builtin = CreationReceiptBuilder.assemble(baseRequest(project = project(bgm = "CAFE_LOFI"), clips = clips))
        assertEquals("CAFE_LOFI", builtin.bgm.trackCode)
        assertEquals("探店 Lo-Fi", builtin.bgm.displayName)
        assertEquals(100, builtin.bgm.bpm)
        assertFalse(builtin.bgm.customImported)
        assertTrue(builtin.bgm.sourceLabel.contains("内置原创无版权合成配乐「探店 Lo-Fi」"))
        assertTrue(builtin.bgm.licenseNote.contains("内置原创无版权合成配乐"))
        assertTrue(builtin.materialSourceLabel.contains("现场实拍 1 段（成片使用 1 段）"))

        val custom = CreationReceiptBuilder.assemble(
            baseRequest(
                project = project(bgm = "NONE", customBgmPath = "/tmp/my_bgm.mp3", customBgmName = "我的旅行配乐", customBgmBpm = 92),
                clips = clips
            )
        )
        assertTrue(custom.bgm.customImported)
        assertEquals("我的旅行配乐", custom.bgm.displayName)
        assertEquals(92, custom.bgm.bpm)
        assertTrue(custom.bgm.sourceLabel.contains("外部导入配乐「我的旅行配乐」"))
        assertTrue(custom.bgm.licenseNote.contains("公开发布前请确认音乐版权"))
        assertFalse(custom.bgm.sourceLabel.contains("/tmp/my_bgm.mp3"))

        val none = CreationReceiptBuilder.assemble(baseRequest(project = project(bgm = "NONE"), clips = clips))
        assertTrue(none.bgm.sourceLabel.contains("未使用背景音乐"))
        assertTrue(none.bgm.licenseNote.contains("未使用背景音乐"))
        assertEquals("无配乐", none.bgm.displayName)
        assertEquals(0, none.bgm.bpm)

        val txt = CreationReceiptFormatter.formatPlainText(custom)
        assertTrue(txt.contains("配乐版权提示："))
        assertTrue(txt.contains("配乐信息：我的旅行配乐（外部导入 · NONE · 92 BPM）"))
    }

    @Test
    fun `material source summary only counts included clips across source types`() {
        val src = write("s.mp4", "source")
        val clips = listOf(
            clip(1L, 0, src.absolutePath, trimEndMs = 2_000L, mediaSourceType = "CAMERA_VIDEO"),
            clip(2L, 1, src.absolutePath, trimEndMs = 2_000L, mediaSourceType = "GALLERY_VIDEO"),
            clip(3L, 2, src.absolutePath, trimEndMs = 2_000L, mediaSourceType = "PHOTO_MOTION"),
            clip(4L, 3, src.absolutePath, trimEndMs = 2_000L, mediaSourceType = "CAMERA_VIDEO", engineTag = "LAN-Relay", contributorTag = "同行伙伴机位"),
            clip(5L, 4, src.absolutePath, include = false, mediaSourceType = "AI_STYLIZED")
        )
        val receipt = CreationReceiptBuilder.assemble(baseRequest(clips = clips))
        assertEquals(4, receipt.sources.size)
        // LAN-Relay 片段在 AiTransparencyBuilder.materialSource 中归为「局域网接力」，按口径汇总
        assertEquals("现场实拍 1 段 · 相册导入 1 段 · 照片运镜 1 段 · 局域网接力 1 段（成片使用 4 段）", receipt.materialSourceLabel)
        assertTrue(receipt.sources.any { it.materialSource == "局域网接力" && it.contributor == "同行伙伴机位" })
        assertFalse(receipt.materialSourceLabel.contains("AI 风格化定格"))
        val json = JSONObject(CreationReceiptJson.formatJson(receipt)).getJSONObject("content")
        assertEquals(receipt.materialSourceLabel, json.getString("materialSourceLabel"))
    }

    // ---------------------------------------------------------------------
    // MP4 元数据
    // ---------------------------------------------------------------------

    @Test
    fun `mp4 metadata entries carry receipt no truthful ai declaration and engine labels`() {
        val src = write("s.mp4", "source")
        val clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L))
        val request = baseRequest(clips = clips, aiDisclosureEnabled = true)
        val report = AiTransparencyBuilder.build(
            project = request.project,
            clips = request.clips,
            facts = request.facts,
            motions = request.motions,
            sfx = request.sfx,
            cues = request.cues,
            telemetry = request.telemetry,
            hasValidKey = request.hasValidKey,
            cloudModel = request.cloudModel,
            aiDisclosureEnabled = true
        )
        val no = CreationReceiptBuilder.issueReceiptNo(request.project, clips, generatedAt, "SINGLE_PORTRAIT_9_16")
        val entries = CreationReceiptBuilder.buildMp4MetadataEntries(no, true, report)
        assertEquals(CreationReceiptBuilder.MP4_METADATA_KEYS, entries.map { it.key })
        val map = entries.associate { it.key to it.value }
        assertEquals(no, map[CreationReceiptBuilder.MP4_KEY_RECEIPT_NO])
        assertEquals(CreationReceiptBuilder.RECEIPT_SCHEMA_ID, map[CreationReceiptBuilder.MP4_KEY_RECEIPT_SCHEMA])
        assertEquals("true", map[CreationReceiptBuilder.MP4_KEY_AI_DISCLOSURE_ENABLED])
        val disclosure = map[CreationReceiptBuilder.MP4_KEY_AI_DISCLOSURE].orEmpty()
        assertTrue(disclosure.contains("AI 辅助声明："))
        assertTrue(disclosure.contains("已开启"))
        assertTrue(disclosure.contains(report.engineSummary.first()))
        assertTrue(disclosure.contains(report.cloudSummary))
        assertFalse(disclosure.contains("。；"))
        assertTrue(disclosure.endsWith("。完整内容以同编号创作回执为准"))
        assertEquals(report.engineSummary.joinToString(" / "), map[CreationReceiptBuilder.MP4_KEY_AI_ENGINES])
        // 内容摘要哈希在导出后生成，不写入 MP4
        assertTrue(entries.none { it.key.contains("hash") || it.value.contains("contentHash") })

        val offEntries = CreationReceiptBuilder.buildMp4MetadataEntries(no, false, report)
        val offMap = offEntries.associate { it.key to it.value }
        assertEquals("false", offMap[CreationReceiptBuilder.MP4_KEY_AI_DISCLOSURE_ENABLED])
        val offDisclosure = offMap[CreationReceiptBuilder.MP4_KEY_AI_DISCLOSURE].orEmpty()
        assertTrue(offDisclosure.contains("未开启"))
        assertTrue(offDisclosure.contains("仍如实记录"))
    }

    @Test
    fun `linked export keeps mp4 receipt number and records actual embedded entries`() {
        val src = write("s.mp4", "source")
        val final = write("final.mp4", "rendered")
        val clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L))
        val request = baseRequest(clips = clips)
        val report = AiTransparencyBuilder.build(
            project = request.project,
            clips = clips,
            facts = emptyList(),
            motions = emptyList(),
            sfx = emptyList(),
            cues = emptyList(),
            telemetry = emptyList(),
            hasValidKey = false,
            cloudModel = request.cloudModel,
            aiDisclosureEnabled = true
        )
        val issuedAt = generatedAt - 5_000L
        val exportNo = CreationReceiptBuilder.issueReceiptNo(request.project, clips, issuedAt, "SINGLE_PORTRAIT_9_16")
        val entries = CreationReceiptBuilder.buildMp4MetadataEntries(exportNo, true, report)
        val linked = LinkedExportInfo(exportNo, issuedAt, entries)
        val receipt = CreationReceiptBuilder.assemble(
            baseRequest(clips = clips, exportedVideoPath = final.absolutePath, linkedExport = linked)
        )
        assertEquals(exportNo, receipt.receiptNo)
        assertTrue(receipt.mp4Metadata.embedded)
        assertEquals(exportNo, receipt.mp4Metadata.receiptNo)
        assertEquals(entries, receipt.mp4Metadata.entries)
        assertEquals(issuedAt, receipt.mp4Metadata.issuedAtMs)
        assertEquals(CreationReceiptBuilder.MP4_METADATA_KEYS, receipt.mp4Metadata.keys)
        assertTrue(receipt.mp4Metadata.note.startsWith("已写入："))
        assertTrue(receipt.aiParticipation.declaration.mp4Embedded)
        assertEquals(exportNo, receipt.finalCut.exportedVideo.linkedReceiptNo)
        assertTrue(receipt.limitations.any { it.contains("InAppMuxer") })

        val json = JSONObject(CreationReceiptJson.formatJson(receipt))
        val content = json.getJSONObject("content")
        assertTrue(content.getJSONObject("mp4Metadata").getBoolean("embedded"))
        assertEquals(entries.size, content.getJSONObject("mp4Metadata").getJSONArray("entries").length())
        assertTrue(CreationReceiptJson.verifyReceiptJson(json.toString()).valid)
        val txt = CreationReceiptFormatter.formatPlainText(receipt)
        assertTrue(txt.contains("MP4 元数据：已写入（回执编号 + AI 辅助声明）"))
        assertTrue(txt.contains("${CreationReceiptBuilder.MP4_KEY_RECEIPT_NO} = $exportNo"))

        // 篡改 MP4 条目内容（同时替换外层与 content 内编号）也会使摘要哈希失效
        val tamperedEntries = json.toString().replace(exportNo, "CLR-20261220-000000000000")
        assertFalse(CreationReceiptJson.verifyReceiptJson(tamperedEntries).valid)

        // 关联信息与回执编号不一致时视为无效，不冒称已写入
        val bogusLinked = linked.copy(receiptNo = "CLR-20261220-000000000000")
        val bogusReceipt = CreationReceiptBuilder.assemble(
            baseRequest(clips = clips, exportedVideoPath = final.absolutePath, linkedExport = bogusLinked)
        )
        assertFalse(bogusReceipt.mp4Metadata.embedded)
        assertTrue(bogusReceipt.mp4Metadata.entries.isEmpty())
        assertNotEquals(bogusLinked.receiptNo, bogusReceipt.receiptNo)
    }

    @Test
    fun `mp4 metadata and linked export codecs round trip and reject malformed data`() {
        val entries = listOf(
            Mp4MetadataEntry("com.cuelens.receipt.no", "CLR-20261220-ABCDEF123456"),
            Mp4MetadataEntry("com.cuelens.ai.disclosure", "AI 辅助声明：已开启；含 \"引号\" 与 换行\n")
        )
        val encodedEntries = CreationReceiptBuilder.encodeMp4MetadataEntries(entries)
        assertEquals(entries, CreationReceiptBuilder.decodeMp4MetadataEntries(encodedEntries))
        assertTrue(CreationReceiptBuilder.decodeMp4MetadataEntries("bad-json").isEmpty())
        assertTrue(CreationReceiptBuilder.decodeMp4MetadataEntries("").isEmpty())

        val linked = LinkedExportInfo("CLR-20261220-ABCDEF123456", 123_456L, entries)
        val encoded = CreationReceiptBuilder.encodeLinkedExport(linked)
        assertEquals(linked, CreationReceiptBuilder.decodeLinkedExport(encoded))

        assertNull(CreationReceiptBuilder.decodeLinkedExport("not-json"))
        assertNull(CreationReceiptBuilder.decodeLinkedExport(encoded.replace("CLR-20261220-ABCDEF123456", "bad-no")))
        assertNull(CreationReceiptBuilder.decodeLinkedExport("""{"receiptNo":"CLR-20261220-ABCDEF123456","issuedAtMs":1,"entries":[]}"""))
    }

    // ---------------------------------------------------------------------
    // 格式化输出
    // ---------------------------------------------------------------------

    @Test
    fun `plain text markdown and printable html contain all required receipt sections`() {
        val src = write("clip.mp4", "source-bytes")
        val final = write("cut.mp4", "final-bytes")
        val receipt = CreationReceiptBuilder.assemble(
            baseRequest(
                clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L)),
                facts = listOf(fact(1L, verified = true), fact(2L, label = "店名", value = "老街咖啡馆", category = "PLACE")),
                chapters = listOf(StoryChapter(id = "c1", title = "开场", startMs = 0L, endMs = 2_000L, clipIds = listOf(1L))),
                exportedVideoPath = final.absolutePath
            )
        )
        val txt = CreationReceiptFormatter.formatPlainText(receipt)
        val required = listOf(
            receipt.receiptNo, receipt.contentHash, receipt.tool.versionName, "versionCode 15",
            "一、项目与成片摘要", "周末探店", "成片时长", "二、源素材清单", "clip.mp4",
            "SHA-256：${CreationReceiptBuilder.sha256Hex("source-bytes")}",
            "三、AI 参与环节与声明", "离线规则编排", "端侧 INT8 轻量模型 + 人脸守卫",
            "四、事实核对", "已核对", "未核对", "五、章节时间戳", "00:00–00:02 开场",
            "六、配乐与素材来源", "七、MP4 元数据与写入说明", "八、核验方式与已知限制",
            "cut.mp4", "工具版本"
        )
        required.forEach { piece ->
            assertTrue("纯文本缺少：$piece", txt.contains(piece))
        }

        val md = CreationReceiptFormatter.formatMarkdown(receipt)
        listOf("# CueLens 可验证创作回执", "## 1. 项目与成片摘要", "## 2. 源素材清单", "## 3. AI 参与环节与声明", "## 4. 事实核对", "## 5. 章节时间戳", "## 6. 配乐与素材来源", "## 7. MP4 元数据与写入说明", "## 8. 核验方式与已知限制")
            .forEach { assertTrue("Markdown 缺少：$it", md.contains(it)) }
        assertTrue(md.contains("| 1 | 00:00–00:02 | 开场 |"))

        val html = CreationReceiptFormatter.formatPrintableHtml(receipt)
        listOf(
            "<!DOCTYPE html>", "<meta charset=\"utf-8\">", "window.print()", "@media print", "@page",
            "回执编号", receipt.receiptNo, receipt.contentHash, "源素材清单", "AI 参与环节与声明",
            "事实核对", "章节时间戳", "配乐与素材来源", "MP4 元数据与可验证性", "核验方式",
            "打印 / 另存为 PDF", "HTTP", "PDF 未直接生成"
        ).filter { it != "HTTP" }.forEach { piece ->
            assertTrue("HTML 缺少：$piece", html.contains(piece))
        }
        assertFalse(html.contains("http://"))
        assertFalse(html.contains("https://"))
        assertFalse(html.contains("<script src"))
        assertTrue(html.trimEnd().endsWith("</html>"))
    }

    @Test
    fun `markdown and html escape untrusted project and fact text`() {
        val src = write("s.mp4", "source")
        val evilTitle = """<script>alert("x")</script> & 店"""
        val receipt = CreationReceiptBuilder.assemble(
            baseRequest(
                project = project(title = evilTitle),
                clips = listOf(clip(1L, 0, src.absolutePath, trimEndMs = 2_000L)),
                facts = listOf(fact(1L, label = "A|B", value = "1|2", verified = true))
            )
        )
        val html = CreationReceiptFormatter.formatPrintableHtml(receipt)
        assertFalse(html.contains("<script>alert"))
        assertTrue(html.contains("&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt; &amp; 店"))
        assertTrue(html.contains("A|B"))

        val md = CreationReceiptFormatter.formatMarkdown(receipt)
        assertTrue(md.contains("A\\|B"))
        assertTrue(md.contains("1\\|2"))
        assertTrue(md.contains("<script>alert(\"x\")</script> & 店"))
    }

    @Test
    fun `display helpers and sticker prefix are stable and safe`() {
        assertEquals("00:04", CreationReceiptFormatter.formatClock(4_000L))
        assertEquals("4.0 秒", CreationReceiptFormatter.formatSeconds(4_000L))
        assertEquals("1.5 秒", CreationReceiptFormatter.formatSeconds(1_500L))
        assertEquals("0 B", CreationReceiptFormatter.formatBytes(0L))
        assertEquals("1.0 KB", CreationReceiptFormatter.formatBytes(1024L))
        assertEquals("2.00 MB", CreationReceiptFormatter.formatBytes(2L * 1024 * 1024))
        assertEquals("2026-12-20 01:39:36 UTC", CreationReceiptFormatter.formatUtcTimestamp(generatedAt))
        assertEquals("ABCDEF12…", CreationReceiptFormatter.shortHash("ABCDEF1234567890", 8))
        assertEquals("不可用", CreationReceiptFormatter.shortHash(null))
        assertEquals("CueLens_Receipt_", CreationReceiptFormatter.buildStickerFileNamePrefix(
            CreationReceiptBuilder.assemble(baseRequest(clips = emptyList())).copy(receiptNo = "bad/no")
        ).take(16))
        val prefix = CreationReceiptFormatter.buildStickerFileNamePrefix(
            CreationReceiptBuilder.assemble(baseRequest(clips = emptyList()))
        )
        assertTrue(prefix.startsWith("CueLens_Receipt_CLR-"))
        assertFalse(prefix.contains(" ") || prefix.contains("/"))
    }
}
