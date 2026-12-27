package com.cuelens.app

import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.releasepack.ReleasePackLogic
import com.cuelens.app.releasepack.ReleasePackPlanner
import com.cuelens.app.releasepack.ReleasePackState
import com.cuelens.app.releasepack.ReleasePhase
import com.cuelens.app.releasepack.ReleasePlatform
import com.cuelens.app.releasepack.ReleaseRequestParser
import com.cuelens.app.releasepack.ReleaseRequestSpec
import com.cuelens.app.releasepack.ReleaseStepKind
import com.cuelens.app.releasepack.ReleaseStepStatus
import com.cuelens.app.releasepack.ReleaseTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「一句话发布物料包」纯 Kotlin 层 JVM 单测：
 * 自然语言解析（含默认值明示）/ 方案与变更预览 / 步骤状态机（单步重试不覆盖已完成项）/
 * manifest 编解码 / 通用文案防幻觉口径 / 文件命名。
 */
class ReleasePackTest {

    private fun specOf(text: String): ReleaseRequestSpec = ReleaseRequestParser.parse(text)

    private fun planOf(
        text: String,
        style: NarrativeStyle = NarrativeStyle.GUIDE,
        aspect: ExportAspectRatio = ExportAspectRatio.ORIGINAL,
        targetSec: Int = 0,
        durationMs: Long = 42_000L,
        clips: Int = 4
    ) = ReleasePackPlanner.plan(
        spec = specOf(text),
        projectTitle = "周末探店",
        currentStyle = style,
        currentAspect = aspect,
        currentTargetSec = targetSec,
        currentDurationMs = durationMs,
        includedClipCount = clips
    )

    // ------------------------------------------------------------------
    // 解析：完整示例句
    // ------------------------------------------------------------------

    @Test
    fun `parse brief example sentence`() {
        val spec = specOf("做一版 30 秒竖屏、活泼点、发小红书")
        assertEquals(30, spec.targetDurationSec)
        assertFalse(spec.durationDefaulted)
        assertEquals(ExportAspectRatio.PORTRAIT_9_16, spec.aspect)
        assertFalse(spec.aspectDefaulted)
        assertEquals(ReleasePlatform.XIAOHONGSHU, spec.platform)
        assertFalse(spec.platformDefaulted)
        assertEquals(ReleaseTone.LIVELY, spec.tone)
        assertFalse(spec.toneDefaulted)
        assertEquals(NarrativeStyle.HUMOR, spec.style)
        assertFalse(spec.styleDefaulted)
        assertTrue(spec.defaultNotes.isEmpty())
        assertFalse(spec.hasAnyDefault)
    }

    @Test
    fun `parse bilibili minute landscape professional`() {
        val spec = specOf("剪一版 1 分钟横屏、干货专业、发B站")
        assertEquals(60, spec.targetDurationSec)
        assertEquals(ExportAspectRatio.LANDSCAPE_16_9, spec.aspect)
        assertEquals(ReleasePlatform.BILIBILI, spec.platform)
        assertEquals(ReleaseTone.PRO, spec.tone)
        assertEquals(NarrativeStyle.GUIDE, spec.style)
        assertFalse(spec.hasAnyDefault)
    }

    @Test
    fun `parse douyin 3x4 calm`() {
        val spec = specOf("45 秒 3:4 舒缓治愈、发抖音")
        assertEquals(45, spec.targetDurationSec)
        assertEquals(ExportAspectRatio.SOCIAL_3_4, spec.aspect)
        assertEquals(ReleasePlatform.DOUYIN, spec.platform)
        assertEquals(ReleaseTone.CALM, spec.tone)
        assertEquals(NarrativeStyle.DIARY, spec.style)
        assertFalse(spec.hasAnyDefault)
    }

    // ------------------------------------------------------------------
    // 解析：默认值与明示
    // ------------------------------------------------------------------

    @Test
    fun `empty input gives all defaults explicitly`() {
        val spec = specOf("")
        assertEquals(ReleaseRequestParser.DEFAULT_DURATION_SEC, spec.targetDurationSec)
        assertTrue(spec.durationDefaulted)
        assertTrue(spec.styleDefaulted)
        assertTrue(spec.aspectDefaulted)
        assertTrue(spec.platformDefaulted)
        assertTrue(spec.toneDefaulted)
        assertEquals(ReleasePlatform.GENERAL, spec.platform)
        assertEquals(NarrativeStyle.GUIDE, spec.style)
        assertEquals(ReleaseTone.NATURAL, spec.tone)
        assertEquals(5, spec.defaultNotes.size)
        assertEquals(5, spec.fields.size)
    }

    @Test
    fun `unrecognized sentence defaults everything`() {
        val spec = specOf("随便做一版好看的视频")
        assertTrue(spec.hasAnyDefault)
        assertEquals(5, spec.defaultNotes.size)
        assertEquals(ExportAspectRatio.PORTRAIT_9_16, spec.aspect)
    }

    @Test
    fun `platform drives defaulted aspect recommendation`() {
        val xhs = specOf("发小红书")
        assertEquals(ExportAspectRatio.SOCIAL_3_4, xhs.aspect)
        assertTrue(xhs.aspectDefaulted)
        assertTrue(xhs.defaultNotes.any { it.contains("按「小红书」推荐") })

        val bili = specOf("发B站")
        assertEquals(ExportAspectRatio.LANDSCAPE_16_9, bili.aspect)
        assertTrue(bili.aspectDefaulted)

        val douyin = specOf("发抖音")
        assertEquals(ExportAspectRatio.PORTRAIT_9_16, douyin.aspect)
        assertTrue(douyin.aspectDefaulted)
    }

    @Test
    fun `explicit aspect overrides platform recommendation`() {
        val spec = specOf("发小红书 16:9")
        assertEquals(ExportAspectRatio.LANDSCAPE_16_9, spec.aspect)
        assertFalse(spec.aspectDefaulted)
    }

    @Test
    fun `tone derives style when style not explicit`() {
        val spec = specOf("温柔一点")
        assertEquals(ReleaseTone.CALM, spec.tone)
        assertEquals(NarrativeStyle.DIARY, spec.style)
        assertFalse(spec.styleDefaulted)
        assertFalse(spec.toneDefaulted)
    }

    @Test
    fun `explicit style keyword wins over tone mapping`() {
        val spec = specOf("活泼但要有攻略感")
        assertEquals(NarrativeStyle.HUMOR, spec.style)
        assertEquals(ReleaseTone.LIVELY, spec.tone)
    }

    // ------------------------------------------------------------------
    // 解析：时长 / 画幅 / 平台别名与边界
    // ------------------------------------------------------------------

    @Test
    fun `duration seconds minutes and half minute`() {
        assertEquals(30, specOf("30s").targetDurationSec)
        assertEquals(30, specOf("半分钟").targetDurationSec)
        assertFalse(specOf("半分钟").durationDefaulted)
        assertEquals(120, specOf("2分钟").targetDurationSec)
        assertEquals(90, specOf("90 秒").targetDurationSec)
    }

    @Test
    fun `duration clamped to safe range`() {
        assertEquals(ReleaseRequestParser.MAX_DURATION_SEC, specOf("9999秒").targetDurationSec)
        assertEquals(ReleaseRequestParser.MIN_DURATION_SEC, specOf("1秒").targetDurationSec)
    }

    @Test
    fun `aspect aliases fullwidth colon and x`() {
        assertEquals(ExportAspectRatio.PORTRAIT_9_16, specOf("9：16").aspect)
        assertEquals(ExportAspectRatio.LANDSCAPE_16_9, specOf("16x9").aspect)
        assertEquals(ExportAspectRatio.SQUARE_1_1, specOf("1:1").aspect)
        assertEquals(ExportAspectRatio.SQUARE_1_1, specOf("方形").aspect)
        assertEquals(ExportAspectRatio.SOCIAL_3_4, specOf("3：4").aspect)
        assertFalse(specOf("9：16").aspectDefaulted)
    }

    @Test
    fun `platform aliases`() {
        assertEquals(ReleasePlatform.XIAOHONGSHU, specOf("发红书").platform)
        assertEquals(ReleasePlatform.BILIBILI, specOf("发bilibili").platform)
        assertEquals(ReleasePlatform.BILIBILI, specOf("发哔哩").platform)
        assertEquals(ReleasePlatform.DOUYIN, specOf("发douyin").platform)
        assertEquals(ReleasePlatform.GENERAL, specOf("通用版本").platform)
        assertFalse(specOf("通用版本").platformDefaulted)
    }

    @Test
    fun `general platform maps to null copy platform`() {
        assertNull(ReleasePlatform.GENERAL.copyPlatform)
        assertEquals(com.cuelens.app.model.PublishPlatform.XIAOHONGSHU, ReleasePlatform.XIAOHONGSHU.copyPlatform)
        assertEquals(com.cuelens.app.model.PublishPlatform.BILIBILI, ReleasePlatform.BILIBILI.copyPlatform)
        assertEquals(com.cuelens.app.model.PublishPlatform.DOUYIN, ReleasePlatform.DOUYIN.copyPlatform)
    }

    @Test
    fun `field summaries mark defaults`() {
        val spec = specOf("30 秒竖屏")
        val duration = spec.fields.first { it.label == "目标时长" }
        assertFalse(duration.defaulted)
        val platform = spec.fields.first { it.label == "发布平台" }
        assertTrue(platform.defaulted)
        assertEquals("通用", platform.value)
    }

    // ------------------------------------------------------------------
    // 计划与变更预览
    // ------------------------------------------------------------------

    @Test
    fun `plan lists all six steps in order`() {
        val plan = planOf("做一版 30 秒竖屏、活泼点、发小红书")
        assertEquals(
            listOf(
                ReleaseStepKind.VIDEO, ReleaseStepKind.COVER, ReleaseStepKind.REVIEW,
                ReleaseStepKind.COPY, ReleaseStepKind.RECEIPT, ReleaseStepKind.BUNDLE
            ),
            plan.steps
        )
    }

    @Test
    fun `plan change preview reflects before and after`() {
        val plan = planOf(
            "做一版 30 秒竖屏、活泼点、发小红书",
            style = NarrativeStyle.DIARY,
            aspect = ExportAspectRatio.LANDSCAPE_16_9,
            targetSec = 60
        )
        val duration = plan.changes.first { it.label == "目标时长" }
        assertEquals("60 秒", duration.before)
        assertEquals("30 秒", duration.after)
        assertTrue(duration.changed)
        val style = plan.changes.first { it.label == "节奏风格" }
        assertEquals(NarrativeStyle.DIARY.displayName, style.before)
        assertEquals(NarrativeStyle.HUMOR.displayName, style.after)
        assertTrue(style.changed)
        val aspect = plan.changes.first { it.label == "导出画幅" }
        assertTrue(aspect.changed)
    }

    @Test
    fun `plan unchanged fields marked not changed`() {
        val plan = planOf(
            "30 秒",
            style = NarrativeStyle.GUIDE,
            aspect = ExportAspectRatio.PORTRAIT_9_16,
            targetSec = 30
        )
        assertFalse(plan.changes.first { it.label == "目标时长" }.changed)
        assertFalse(plan.changes.first { it.label == "节奏风格" }.changed)
        assertFalse(plan.changes.first { it.label == "导出画幅" }.changed)
    }

    @Test
    fun `plan draft version name within limit`() {
        val plan = planOf("做一版 30 秒竖屏、活泼点、发小红书")
        assertTrue(plan.draftVersionName.length <= ReleasePackPlanner.VERSION_NAME_MAX)
        assertTrue(plan.draftVersionName.startsWith("发布包"))
    }

    @Test
    fun `plan edit instruction is offline edit directive`() {
        val plan = planOf("做一版 30 秒竖屏、活泼点、发小红书")
        assertTrue(plan.editInstruction.contains("精剪"))
        assertTrue(plan.editInstruction.contains("30 秒"))
        assertTrue(plan.editInstruction.contains(NarrativeStyle.HUMOR.displayName))
        assertTrue(plan.editInstruction.contains("不编造"))
    }

    @Test
    fun `plan notes include defaults offline and rollback`() {
        val plan = planOf("随便做一版")
        assertTrue(plan.notes.any { it.contains("版本草稿") })
        assertTrue(plan.notes.any { it.contains("端侧离线") })
        assertTrue(plan.notes.any { it.contains("不自动上传") })
        assertTrue(plan.notes.any { it.contains("目标时长未识别") })
    }

    @Test
    fun `plan warns when no included clips`() {
        val plan = planOf("30 秒", clips = 0)
        assertTrue(plan.notes.any { it.contains("没有启用的片段") })
    }

    @Test
    fun `plan formats current duration minutes`() {
        val plan = planOf("30 秒", durationMs = 65_000L)
        val row = plan.changes.first { it.label == "当前成片时长" }
        assertEquals("1 分 5 秒", row.before)
    }

    // ------------------------------------------------------------------
    // 步骤状态机
    // ------------------------------------------------------------------

    private fun startedState(): ReleasePackState {
        val plan = planOf("做一版 30 秒竖屏、活泼点、发小红书")
        return ReleasePackLogic.start(plan, "/data/release_test", makeZip = true, useCloudCopy = false)
    }

    @Test
    fun `start marks first step running`() {
        val state = startedState()
        assertEquals(ReleasePhase.RUNNING, state.phase)
        assertEquals(ReleaseStepKind.VIDEO, state.activeKind)
        assertEquals(ReleaseStepStatus.RUNNING, state.steps.first().status)
        assertEquals(1, state.steps.first().attempts)
        assertTrue(state.steps.drop(1).all { it.status == ReleaseStepStatus.PENDING })
    }

    @Test
    fun `progress only updates active running step`() {
        var state = startedState()
        state = ReleasePackLogic.updateProgress(state, ReleaseStepKind.VIDEO, 40)
        assertEquals(40, state.steps.first().progressPercent)
        // 非当前步骤忽略
        val unchanged = ReleasePackLogic.updateProgress(state, ReleaseStepKind.COVER, 90)
        assertEquals(state, unchanged)
    }

    @Test
    fun `success advances and finishes`() {
        var state = startedState()
        ReleaseStepKind.entries.forEachIndexed { idx, kind ->
            state = ReleasePackLogic.onSuccess(state, kind, "/data/out_$idx", "ok")
        }
        assertEquals(ReleasePhase.FINISHED, state.phase)
        assertNull(state.activeKind)
        assertEquals(6, state.successCount)
        assertEquals(100, state.overallPercent)
    }

    @Test
    fun `error pauses and keeps completed outputs`() {
        var state = startedState()
        state = ReleasePackLogic.onSuccess(state, ReleaseStepKind.VIDEO, "/data/final.mp4", "导出完成")
        state = ReleasePackLogic.onError(state, ReleaseStepKind.COVER, "无候选帧")
        assertEquals(ReleasePhase.PAUSED, state.phase)
        assertEquals(ReleaseStepKind.COVER, state.activeKind)
        val video = state.steps.first { it.kind == ReleaseStepKind.VIDEO }
        assertEquals(ReleaseStepStatus.SUCCESS, video.status)
        assertEquals("/data/final.mp4", video.outputPath)
        val cover = state.steps.first { it.kind == ReleaseStepKind.COVER }
        assertEquals(ReleaseStepStatus.FAILED, cover.status)
        assertEquals("无候选帧", cover.errorMessage)
    }

    @Test
    fun `retry only failed or skipped step`() {
        var state = startedState()
        state = ReleasePackLogic.onError(state, ReleaseStepKind.VIDEO, "导出失败")
        // 运行中的步骤不可重试
        assertNull(ReleasePackLogic.retry(startedState(), ReleaseStepKind.VIDEO))
        val retried = ReleasePackLogic.retry(state, ReleaseStepKind.VIDEO)!!
        assertEquals(ReleasePhase.RUNNING, retried.phase)
        assertEquals(ReleaseStepKind.VIDEO, retried.activeKind)
        assertEquals(2, retried.steps.first().attempts)
        assertEquals(0, retried.steps.first().progressPercent)
        // 已完成步骤不可重试
        var finished = startedState()
        ReleaseStepKind.entries.forEachIndexed { idx, kind ->
            finished = ReleasePackLogic.onSuccess(finished, kind, "/data/out_$idx")
        }
        assertNull(ReleasePackLogic.retry(finished, ReleaseStepKind.VIDEO))
    }

    @Test
    fun `retry success does not overwrite completed items`() {
        var state = startedState()
        state = ReleasePackLogic.onSuccess(state, ReleaseStepKind.VIDEO, "/data/final.mp4")
        state = ReleasePackLogic.onError(state, ReleaseStepKind.COVER, "渲染失败")
        state = ReleasePackLogic.retry(state, ReleaseStepKind.COVER)!!
        state = ReleasePackLogic.onSuccess(state, ReleaseStepKind.COVER, "/data/cover.jpg")
        assertEquals("/data/final.mp4", state.steps.first { it.kind == ReleaseStepKind.VIDEO }.outputPath)
        assertEquals(ReleaseStepKind.REVIEW, state.activeKind)
        assertEquals(ReleasePhase.RUNNING, state.phase)
    }

    @Test
    fun `skip failed advances to next pending`() {
        var state = startedState()
        state = ReleasePackLogic.onError(state, ReleaseStepKind.VIDEO, "导出失败")
        state = ReleasePackLogic.skip(state, ReleaseStepKind.VIDEO)!!
        assertEquals(ReleaseStepStatus.SKIPPED, state.steps.first().status)
        assertEquals(ReleaseStepKind.COVER, state.activeKind)
        assertEquals(1, state.skippedCount)
        // 非失败项不可跳过
        assertNull(ReleasePackLogic.skip(state, ReleaseStepKind.COVER))
    }

    @Test
    fun `retry after finish refreshes bundle but keeps artifacts`() {
        var state = startedState()
        ReleaseStepKind.entries.forEachIndexed { idx, kind ->
            state = ReleasePackLogic.onSuccess(state, kind, "/data/out_$idx")
        }
        // 模拟封面失败后重跑：先把封面置为失败态（通过重新构造 PAUSED 场景）
        var failed = startedState()
        failed = ReleasePackLogic.onSuccess(failed, ReleaseStepKind.VIDEO, "/data/final.mp4")
        failed = ReleasePackLogic.onError(failed, ReleaseStepKind.COVER, "失败")
        failed = ReleasePackLogic.skip(failed, ReleaseStepKind.COVER)!!
        // 依次完成剩余步骤
        listOf(ReleaseStepKind.REVIEW, ReleaseStepKind.COPY, ReleaseStepKind.RECEIPT, ReleaseStepKind.BUNDLE).forEachIndexed { idx, kind ->
            failed = ReleasePackLogic.onSuccess(failed, kind, "/data/late_$idx")
        }
        assertEquals(ReleasePhase.FINISHED, failed.phase)
        // 结束后单步重试被跳过的封面
        val retried = ReleasePackLogic.retry(failed, ReleaseStepKind.COVER)!!
        assertEquals(ReleaseStepKind.COVER, retried.activeKind)
        val after = ReleasePackLogic.onSuccess(retried, ReleaseStepKind.COVER, "/data/cover_new.jpg")
        // 清单步骤被重置并自动进入刷新（RUNNING），其余已完成产物路径不变
        assertEquals(ReleaseStepStatus.RUNNING, after.steps.first { it.kind == ReleaseStepKind.BUNDLE }.status)
        assertEquals("/data/final.mp4", after.steps.first { it.kind == ReleaseStepKind.VIDEO }.outputPath)
        assertEquals("/data/late_0", after.steps.first { it.kind == ReleaseStepKind.REVIEW }.outputPath)
        assertEquals(ReleaseStepKind.BUNDLE, after.activeKind)
    }

    @Test
    fun `overall percent mixes statuses`() {
        var state = startedState()
        state = ReleasePackLogic.onSuccess(state, ReleaseStepKind.VIDEO, "/data/final.mp4")
        state = ReleasePackLogic.updateProgress(state, ReleaseStepKind.COVER, 50)
        // 100 + 50 + 0*4 = 150 / 6 = 25
        assertEquals(25, state.overallPercent)
    }

    @Test
    fun `summary text per phase`() {
        val running = startedState()
        assertTrue(ReleasePackLogic.summaryText(running).contains("成片导出"))
        val paused = ReleasePackLogic.onError(running, ReleaseStepKind.VIDEO, "失败")
        assertTrue(ReleasePackLogic.summaryText(paused).contains("单步重试"))
        var finished = running
        ReleaseStepKind.entries.forEachIndexed { idx, kind ->
            finished = ReleasePackLogic.onSuccess(finished, kind, "/data/out_$idx")
        }
        assertTrue(ReleasePackLogic.summaryText(finished).contains("6 项完成"))
        assertEquals("", ReleasePackLogic.summaryText(ReleasePackState()))
    }

    // ------------------------------------------------------------------
    // 命名与 manifest
    // ------------------------------------------------------------------

    @Test
    fun `file naming follows batch export conventions`() {
        val folder = ReleasePackLogic.packFolderName("周末探店:测试?", 1700000000000L)
        assertTrue(folder.startsWith("release_"))
        assertTrue(folder.endsWith("_1700000000000"))
        assertFalse(folder.contains(":"))
        assertEquals("final_9x16.mp4", ReleasePackLogic.videoFileName("9x16"))
        assertEquals("cover_3x4.jpg", ReleasePackLogic.coverFileName("3x4"))
        assertEquals("manifest.json", ReleasePackLogic.MANIFEST_FILE_NAME)
        assertEquals("$folder.zip", ReleasePackLogic.zipFileName(folder))
    }

    private fun sampleManifest(): ReleasePackLogic.Manifest = ReleasePackLogic.Manifest(
        projectTitle = "周末探店",
        createdAtMs = 1700000000000L,
        requestText = "做一版 30 秒竖屏、活泼点、发小红书",
        platformLabel = "小红书",
        toneLabel = "活泼轻快",
        styleLabel = "搞笑吐槽",
        aspectLabel = "竖屏 9:16",
        targetDurationSec = 30,
        copySourceLabel = "端侧离线规则（无上传）",
        draftVersionName = "发布包·小红书·30s",
        items = listOf(
            ReleasePackLogic.ManifestItem("VIDEO", "成片导出", "已完成", "final_9x16.mp4", "abc123", 1024L, "Media3 导出"),
            ReleasePackLogic.ManifestItem("COVER", "封面", "失败", "", null, 0L, "无候选帧")
        )
    )

    @Test
    fun `manifest encode decode roundtrip`() {
        val manifest = sampleManifest()
        val json = ReleasePackLogic.encodeManifest(manifest)
        val decoded = ReleasePackLogic.decodeManifest(json)!!
        assertEquals(manifest.projectTitle, decoded.projectTitle)
        assertEquals(manifest.createdAtMs, decoded.createdAtMs)
        assertEquals(manifest.requestText, decoded.requestText)
        assertEquals(manifest.platformLabel, decoded.platformLabel)
        assertEquals(manifest.targetDurationSec, decoded.targetDurationSec)
        assertEquals(manifest.draftVersionName, decoded.draftVersionName)
        assertEquals(2, decoded.items.size)
        assertEquals("abc123", decoded.items[0].sha256)
        assertNull(decoded.items[1].sha256)
        assertEquals("失败", decoded.items[1].status)
        assertTrue(json.contains("cuelens.release-pack"))
    }

    @Test
    fun `manifest decode rejects wrong schema or garbage`() {
        assertNull(ReleasePackLogic.decodeManifest("{}"))
        assertNull(ReleasePackLogic.decodeManifest("not json"))
        assertNull(ReleasePackLogic.decodeManifest("""{"schema":"other"}"""))
    }

    @Test
    fun `manifest items from steps digest only success`() {
        var state = startedState()
        state = ReleasePackLogic.onSuccess(state, ReleaseStepKind.VIDEO, "/data/final.mp4", "导出完成")
        state = ReleasePackLogic.onError(state, ReleaseStepKind.COVER, "失败")
        val items = ReleasePackLogic.manifestItemsFromSteps(state.steps) { path ->
            assertEquals("/data/final.mp4", path)
            "sha" to 2048L
        }
        assertEquals("sha", items.first { it.kind == "VIDEO" }.sha256)
        assertEquals(2048L, items.first { it.kind == "VIDEO" }.sizeBytes)
        val cover = items.first { it.kind == "COVER" }
        assertNull(cover.sha256)
        assertEquals(0L, cover.sizeBytes)
        assertEquals("失败", cover.detail)
    }

    // ------------------------------------------------------------------
    // 通用文案防幻觉口径
    // ------------------------------------------------------------------

    @Test
    fun `general copy only uses verified facts`() {
        val pack = ReleasePackLogic.composeGeneralCopy(
            projectTitle = "周末探店",
            userIntent = "记录真实体验",
            speechSnippets = listOf("这家店环境不错"),
            verifiedFactLines = listOf("店名: 示例咖啡", "价格: 38 元"),
            tone = ReleaseTone.NATURAL
        )
        assertTrue(pack.body.contains("示例咖啡"))
        assertTrue(pack.body.contains("38 元"))
        assertEquals(listOf("店名: 示例咖啡", "价格: 38 元"), pack.verifiedFactsUsed)
        assertTrue(pack.titles.all { it.contains("周末探店") })
        assertTrue(pack.body.contains("这家店环境不错"))
    }

    @Test
    fun `general copy without facts fabricates nothing`() {
        val pack = ReleasePackLogic.composeGeneralCopy(
            projectTitle = "周末探店",
            userIntent = "",
            speechSnippets = emptyList(),
            verifiedFactLines = emptyList(),
            tone = ReleaseTone.NATURAL
        )
        assertTrue(pack.verifiedFactsUsed.isEmpty())
        assertFalse(pack.body.contains("已核对真实信息"))
        assertTrue(pack.body.contains("真实"))
    }

    @Test
    fun `general copy tone opening applied`() {
        val lively = ReleasePackLogic.composeGeneralCopy("标题", "", emptyList(), emptyList(), ReleaseTone.LIVELY)
        assertTrue(lively.body.startsWith(ReleaseTone.LIVELY.openingLine))
        val natural = ReleasePackLogic.composeGeneralCopy("标题", "", emptyList(), emptyList(), ReleaseTone.NATURAL)
        assertFalse(natural.body.startsWith("节奏轻快"))
    }

    @Test
    fun `copy file format includes platform tone source and chapters`() {
        val pack = ReleasePackLogic.composeGeneralCopy("周末探店", "", listOf("口述摘句"), listOf("店名: 示例"), ReleaseTone.LIVELY)
            .copy(chapterTimestamps = listOf("01 00:00–00:07 开场"), chapterSourceLabel = "端侧规则（离线）")
        val text = ReleasePackLogic.formatCopyFile(pack, "通用", ReleaseTone.LIVELY, "端侧离线规则（无上传）")
        assertTrue(text.contains("目标平台：通用"))
        assertTrue(text.contains("文案语气：活泼轻快"))
        assertTrue(text.contains("文案来源：端侧离线规则（无上传）"))
        assertTrue(text.contains("01 00:00–00:07 开场"))
        assertTrue(text.contains("端侧规则（离线）"))
        assertTrue(text.contains("店名: 示例"))
    }

    @Test
    fun `general copy differs from platform template`() {
        val general = ReleasePackLogic.composeGeneralCopy("周末探店", "意图", listOf("口述"), emptyList(), ReleaseTone.NATURAL)
        val offline = com.cuelens.app.cloud.PublishPackGenerator.buildOfflineCopyPack(
            project = com.cuelens.app.data.ProjectEntity(title = "周末探店", templateName = "CUSTOM", userIntent = "意图"),
            speechSnippets = listOf("口述"),
            verifiedFacts = emptyList(),
            platform = com.cuelens.app.model.PublishPlatform.XIAOHONGSHU
        )
        assertNotEquals(general.body, offline.body)
    }
}
