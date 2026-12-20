package com.cuelens.app.cloud

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.ChapterPlannerEngine
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ChapterClipInput
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FactCheckDraft
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 完全程序生成的匿名演示项目：无校名、人名、本机路径或版权素材。
 * 5 段 640×360 / 12fps / 4 秒 MP4 首次写入应用私有目录，供离线编排、核对与 Media3 导出。
 */
object DemoProjectFactory {
    const val DEMO_TITLE = "演示数据 · 街角咖啡小店"
    const val TIME_CAPSULE_DEMO_TITLE = "演示数据 · 时间胶囊历史素材"
    const val DEMO_MARKER = "[演示数据]"
    const val DEMO_ENGINE_TAG = "程序生成演示素材"
    const val CLIP_DURATION_MS = 4_000L

    data class DemoSeed(
        val project: ProjectEntity,
        val slots: List<ShotSlotEntity>,
        val clips: List<ClipEntity>,
        val facts: List<FactCheckDraft>
    )

    /**
     * 时间胶囊演示素材种子：9 段克隆自演示工程 MP4 的历史片段（不新增渲染文件），
     * 仅用于在时间胶囊面板中一键体验「去年今日 / 本学期回顾 / 同店二刷 / 旅行重温」。
     * 全部片段带 [DEMO_MARKER] / 演示数据 标签，默认不安装，只有用户主动点击载入时才写入本机数据库。
     */
    data class TimeCapsuleDemoSeed(
        val project: ProjectEntity,
        val clips: List<ClipEntity>,
        /** 每段素材复用的演示工程视频序号（0..4，循环使用），由安装器回填 filePath / thumbnailPath。 */
        val sourceSceneIndices: List<Int>
    )

    fun buildTimeCapsuleDemoSeed(
        projectId: Long,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): TimeCapsuleDemoSeed {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val lastYearToday = today.minusYears(1)
        val tripDay = today.minusDays(100)
        val revisitFirstDay = today.minusDays(73)
        val revisitSecondDay = today.minusDays(10)
        fun at(date: LocalDate, hour: Int, minute: Int): Long =
            date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

        data class Spec(
            val capturedAt: Long,
            val sourceSceneIndex: Int,
            val shotType: ShotType,
            val sharpness: Int,
            val exposure: Int,
            val stability: Int,
            val voice: String,
            val location: String,
            val tags: String
        )

        val specs = listOf(
            Spec(
                at(lastYearToday, 11, 30), 3, ShotType.CLOSE_UP, 91, 88, 92,
                "去年今日第一次来这家咖啡小店，拿铁18元。", "演示数据 · 虚构街角咖啡小店", "演示数据,程序生成,暖调美食"
            ),
            Spec(
                at(lastYearToday, 12, 10), 2, ShotType.MEDIUM, 86, 84, 88,
                "去年今日的窗边座位，下午的光线很舒服。", "演示数据 · 虚构街角咖啡小店", "演示数据,程序生成,暖调美食"
            ),
            Spec(
                at(tripDay, 10, 0), 0, ShotType.WIDE, 90, 86, 90,
                "周末坐高铁去虚构滨海小城旅行。", "演示数据 · 虚构滨海小城", "演示数据,程序生成,晴空,户外"
            ),
            Spec(
                at(tripDay, 15, 20), 0, ShotType.WIDE, 88, 85, 89,
                "海边的日落太治愈了。", "演示数据 · 虚构滨海小城", "演示数据,程序生成,日落黄昏,户外"
            ),
            Spec(
                at(tripDay.plusDays(1), 9, 40), 1, ShotType.MEDIUM, 85, 84, 86,
                "第二天在老街漫游，吃了海鲜面。", "演示数据 · 虚构滨海小城", "演示数据,程序生成,户外,绿植"
            ),
            Spec(
                at(revisitFirstDay, 14, 0), 3, ShotType.CLOSE_UP, 87, 85, 89,
                "第一次来街角咖啡小店，点了招牌拿铁。", "演示数据 · 虚构街角咖啡小店", "演示数据,程序生成,暖调美食"
            ),
            Spec(
                at(revisitSecondDay, 15, 0), 2, ShotType.MEDIUM, 89, 86, 91,
                "二刷街角咖啡小店，这次试试新品。", "演示数据 · 虚构街角咖啡小店", "演示数据,程序生成,暖调美食"
            ),
            Spec(
                now - 1_000L, 0, ShotType.WIDE, 86, 84, 88,
                "本学期在校园广场记录了一次社团活动。", "演示数据 · 虚构校园广场", "演示数据,程序生成,人像画面"
            ),
            Spec(
                now, 4, ShotType.TALKING, 88, 86, 90,
                "本学期社团活动圆满结束，大家一起合影。", "演示数据 · 虚构校园广场", "演示数据,程序生成,人像画面"
            )
        ).sortedBy { it.capturedAt }

        val project = ProjectEntity(
            id = projectId,
            title = TIME_CAPSULE_DEMO_TITLE,
            templateName = SceneTemplate.CUSTOM.name,
            userIntent = "$DEMO_MARKER 程序生成的时间胶囊历史素材样本（非真实拍摄）：含去年今日、同店二刷、旅行重温与本学期片段。",
            createdAt = now,
            updatedAt = now,
            lastPlanEngine = "演示数据 · 时间胶囊素材",
            narrativeStyle = NarrativeStyle.DIARY.name,
            bgmTrack = BgmTrack.CITY_CHILL.name,
            targetDurationSec = 0,
            sharingScope = "PRIVATE",
            aspectRatio = "ORIGINAL",
            isDemoData = true
        )
        val clips = specs.mapIndexed { index, spec ->
            ClipEntity(
                id = 0L,
                projectId = projectId,
                slotId = null,
                filePath = "",
                durationMs = CLIP_DURATION_MS,
                shotType = spec.shotType.name,
                sharpnessScore = spec.sharpness,
                exposureScore = spec.exposure,
                stabilityScore = spec.stability,
                engineTag = DEMO_ENGINE_TAG,
                voiceNote = "$DEMO_MARKER ${spec.voice}",
                locationHint = spec.location,
                capturedAt = spec.capturedAt,
                timelineOrder = index,
                includeInEdit = true,
                selectionReason = "演示数据 · 时间胶囊历史素材",
                subtitleDraft = spec.voice,
                trimStartMs = 0L,
                trimEndMs = CLIP_DURATION_MS,
                visualTags = spec.tags,
                contributorTag = "演示数据"
            )
        }
        return TimeCapsuleDemoSeed(
            project = project,
            clips = clips,
            sourceSceneIndices = specs.map { it.sourceSceneIndex }
        )
    }

    fun buildSeed(projectId: Long, now: Long = System.currentTimeMillis()): DemoSeed {
        val project = ProjectEntity(
            id = projectId,
            title = DEMO_TITLE,
            templateName = SceneTemplate.FOOD_EXPLORE.name,
            userIntent = "$DEMO_MARKER 用 5 个镜头记录一次虚构的街角咖啡探店，体验离线编排、事实核对与导出。",
            createdAt = now,
            updatedAt = now,
            lastPlanEngine = "演示数据 · 待离线编排",
            narrativeStyle = "GUIDE",
            bgmTrack = "CAFE_LOFI",
            targetDurationSec = 20,
            sharingScope = "PRIVATE",
            aspectRatio = "ORIGINAL",
            blurPasserbyFaces = false,
            isDemoData = true
        )
        val specs = listOf(
            SlotSpec("演示 · 街角环境全景", ShotType.WIDE, "交代虚构小店与街道的空间关系（3~5 秒）"),
            SlotSpec("演示 · 推门入座转场", ShotType.TRANSITION, "用遮挡移开完成进入室内的视觉衔接"),
            SlotSpec("演示 · 桌面与座位中景", ShotType.MEDIUM, "呈现桌面布局和座位关系"),
            SlotSpec("演示 · 咖啡拉花特写", ShotType.CLOSE_UP, "靠近拍杯面纹理，注意稳定与对焦"),
            SlotSpec("演示 · 现场感受口述", ShotType.TALKING, "录一句虚构的口感、价格与推荐理由")
        )
        val slots = specs.mapIndexed { index, spec ->
            ShotSlotEntity(
                id = 0L,
                projectId = projectId,
                orderIndex = index,
                title = spec.title,
                shotType = spec.type.name,
                guidance = spec.guidance,
                isCompleted = false
            )
        }
        val notes = listOf(
            "",
            "",
            "$DEMO_MARKER 桌面是暖色灯光，座位很安静。",
            "$DEMO_MARKER 咖啡拉花轮廓清楚，杯垫是米白色。",
            "$DEMO_MARKER 这杯拿铁18元，奶泡比较细，窗边光线很舒服。"
        )
        val clips = specs.mapIndexed { index, spec ->
            ClipEntity(
                id = 0L,
                projectId = projectId,
                slotId = 0L,
                filePath = "", // 由 Android 端生成视频后回填，纯 JVM 种子不依赖本机路径。
                durationMs = CLIP_DURATION_MS,
                shotType = spec.type.name,
                sharpnessScore = 88 - index * 2,
                exposureScore = 86,
                stabilityScore = 90 - index * 2,
                engineTag = DEMO_ENGINE_TAG,
                voiceNote = notes[index],
                locationHint = if (index == 0) "$DEMO_MARKER 虚构街角咖啡小店" else "",
                capturedAt = now + index * 1_000L,
                timelineOrder = index,
                includeInEdit = true,
                selectionReason = "演示数据 · 等待离线编排",
                subtitleDraft = notes[index].removePrefix("$DEMO_MARKER "),
                visualTags = "演示数据,程序生成",
                contributorTag = "演示数据"
            )
        }
        val facts = listOf(
            FactCheckDraft(FactCategory.PRICE, "演示数据 · 口述价格", "18元", sourceClipId = 0L),
            FactCheckDraft(FactCategory.PLACE, "演示数据 · 拍摄地点", "虚构街角咖啡小店", sourceClipId = 0L),
            FactCheckDraft(FactCategory.OTHER, "演示数据 · 体验描述", "奶泡细腻、窗边光线舒适（虚构）", sourceClipId = 0L)
        )
        // 演示工程自带一份端侧规则生成的章节（标注来源与切分依据），首次打开剪辑台即可看到章节轨与章节卡
        val chapterPlan = ChapterPlannerEngine.plan(
            clips = clips.mapIndexed { index, clip ->
                ChapterClipInput(
                    clipId = index + 1L,
                    orderIndex = index,
                    shotType = specs[index].type,
                    slotTitle = specs[index].title,
                    startMs = index * CLIP_DURATION_MS,
                    endMs = (index + 1) * CLIP_DURATION_MS,
                    voiceNote = notes[index],
                    subtitleText = clip.subtitleDraft,
                    verifiedFactValues = if (index == 4) listOf("18元") else emptyList()
                )
            },
            style = NarrativeStyle.GUIDE,
            isDemoData = true
        )
        val demoProject = project.copy(chaptersJson = ChapterCodec.encode(chapterPlan.chapters, chapterPlan.engineLabel, false))
        return DemoSeed(demoProject, slots, clips, facts)
    }

    fun materializeFacts(projectId: Long, clipIds: List<Long>): List<FactCheckEntity> =
        listOf(
            FactCheckEntity(projectId = projectId, category = FactCategory.PRICE.name,
                label = "演示数据 · 口述价格", valueText = "18元", sourceClipId = clipIds.getOrNull(4)),
            FactCheckEntity(projectId = projectId, category = FactCategory.PLACE.name,
                label = "演示数据 · 拍摄地点", valueText = "虚构街角咖啡小店", sourceClipId = clipIds.getOrNull(0)),
            FactCheckEntity(projectId = projectId, category = FactCategory.OTHER.name,
                label = "演示数据 · 体验描述", valueText = "奶泡细腻、窗边光线舒适（虚构）", sourceClipId = clipIds.getOrNull(4))
        )

    private data class SlotSpec(val title: String, val type: ShotType, val guidance: String)
}
