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
 *
 * R18（开发版 v0.23.0 / 32，非比赛冻结版 v0.21.1）主线：
 * - 5 段 640×360 / 30fps / 4 秒无声 MP4 首次写入应用私有目录，供离线编排、核对与 Media3 导出；
 * - 6 个分镜槽位中「桌边插座特写」故意缺失，形成 1 个可恢复缺口；
 * - 口述原句「窗边很适合自习，但我坐的这桌没看到插座」保留限定范围（只说我坐的这桌，不推断全店）；
 * - 第 3 段「窗边自习桌中景」带候选标签，供「只换画面，保留原声」试用；拒绝相机权限时也能完成替换。
 */
object DemoProjectFactory {
    const val DEMO_TITLE = "演示数据 · 窗边自习桌"
    const val TIME_CAPSULE_DEMO_TITLE = "演示数据 · 时间胶囊历史素材"
    const val DEMO_MARKER = "[演示数据]"
    const val DEMO_ENGINE_TAG = "程序生成演示素材"
    const val CLIP_DURATION_MS = 4_000L

    // 与应用版本独立，旧工程继续引用其原始素材，不原地替换已编辑的工程。
    const val MEDIA_REVISION = "cfr30_v1"
    const val MEDIA_MARKER = "演示素材：30fps（$MEDIA_REVISION）"

    /** 当前演示版本标注：开发版，不得与比赛冻结版 v0.21.1 / 29 混用。 */
    const val DEMO_VERSION_LABEL = "演示版本 v0.23.0 / 32（开发版，非比赛冻结版 v0.21.1）"
    const val DEMO_SOURCE_NOTE = "素材来源：应用内 Canvas + MediaCodec 程序生成，无声；无外部版权画面与真实个人素材"

    /** 主线原句（与 P09 分镜同一句；仅作演示文本，不是真实用户原声）。 */
    const val MAIN_QUOTE = "窗边很适合自习，但我坐的这桌没看到插座"
    const val MAIN_QUOTE_SCOPE_NOTE = "限定范围：只说我坐的这桌，不推断整家店"
    const val GAP_SLOT_TITLE = "演示 · 桌边插座特写"
    const val GAP_SLOT_GUIDANCE = "回应口述「没看到插座」：只拍我坐的这桌桌边是否有插座；没看到就保留限定说法，不推断全店"
    const val CANDIDATE_CLIP_TAG = "演示换画面候选"
    const val CANDIDATE_CLIP_LABEL = "演示 · 窗边自习桌中景"
    const val SCOPED_FACT_VALUE = "仅我坐的这桌没看到插座（不推断全店）"

    data class DemoSeed(
        val project: ProjectEntity,
        val slots: List<ShotSlotEntity>,
        val clips: List<ClipEntity>,
        val facts: List<FactCheckDraft>,
        /** 每段素材对应的槽位下标；R18 起第 5 段口述对应第 6 个槽位，中间第 5 个槽位（插座特写）故意留空。 */
        val clipSlotIndices: List<Int> = clips.indices.toList()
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

    /** 是否为当前版本（R18 窗边自习桌）的演示工程：必须同时带演示标识、当前标题及素材版本。 */
    fun isCurrentDemoProject(project: ProjectEntity): Boolean =
        project.isDemoData && project.title.startsWith(DEMO_TITLE) && MEDIA_MARKER in project.userIntent

    /** 口述主片：携带主线原句的片段（用于「只换画面，保留原声」）。 */
    fun isDemoQuoteClip(clip: ClipEntity): Boolean =
        clip.voiceNote.contains(MAIN_QUOTE) || clip.subtitleDraft.contains(MAIN_QUOTE)

    /** 可试用的画面候选：带候选标签的生成素材（第 3 段「窗边自习桌中景」）。 */
    fun isDemoPictureCandidate(clip: ClipEntity): Boolean =
        clip.visualTags.split(',').any { it.trim() == CANDIDATE_CLIP_TAG }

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
            templateName = SceneTemplate.CUSTOM.name,
            userIntent = "$DEMO_MARKER 程序生成的窗边自习桌演示（非真实拍摄）：5 段生成画面 + 1 个缺口，" +
                "体验发现缺口、补拍或用示例画面替换、核对导出。主线原句：$MAIN_QUOTE（$MAIN_QUOTE_SCOPE_NOTE）。$DEMO_VERSION_LABEL。$MEDIA_MARKER。",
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
            SlotSpec("演示 · 窗边自习区全景", ShotType.WIDE, "交代窗边座位、光线与整体空间（3~5 秒）"),
            SlotSpec("演示 · 推门入座转场", ShotType.TRANSITION, "用遮挡移开完成进入室内的视觉衔接"),
            SlotSpec(CANDIDATE_CLIP_LABEL, ShotType.MEDIUM, "呈现窗边桌面、座位与自习状态"),
            SlotSpec("演示 · 桌面与饮品细节", ShotType.CLOSE_UP, "靠近拍杯面与桌面纹理，注意稳定与对焦"),
            SlotSpec(GAP_SLOT_TITLE, ShotType.CLOSE_UP, GAP_SLOT_GUIDANCE),
            SlotSpec("演示 · 现场口述（限定范围）", ShotType.TALKING, "录一句真实感受：$MAIN_QUOTE。只描述我坐的这桌，不推断全店。")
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
        // 5 段素材依次对应槽位 0、1、2、3、5；槽位 4「桌边插座特写」没有素材，形成可恢复缺口。
        val clipSlotIndices = listOf(0, 1, 2, 3, 5)
        val notes = listOf(
            "",
            "",
            "",
            "",
            "$DEMO_MARKER $MAIN_QUOTE。"
        )
        val visualTags = listOf(
            "演示数据,程序生成,窗边,自习区,环境",
            "演示数据,程序生成,推门,转场",
            "演示数据,程序生成,窗边,自习桌,桌面,$CANDIDATE_CLIP_TAG",
            "演示数据,程序生成,桌面,杯垫,细节",
            "演示数据,程序生成,口述,限定范围"
        )
        val selectionReasons = listOf(
            "演示数据 · 窗边自习区全景",
            "演示数据 · 推门入座转场",
            "演示数据 · 换画面候选（窗边自习桌中景）",
            "演示数据 · 桌面与饮品细节",
            "演示数据 · 口述镜头（保留原声与限定范围）"
        )
        val locationHints = listOf("$DEMO_MARKER 虚构大学城 · 窗边自习咖啡店", "", "", "", "")
        val clips = clipSlotIndices.mapIndexed { index, slotIndex ->
            val spec = specs[slotIndex]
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
                locationHint = locationHints[index],
                capturedAt = now + index * 1_000L,
                timelineOrder = index,
                includeInEdit = true,
                selectionReason = selectionReasons[index],
                subtitleDraft = notes[index].removePrefix("$DEMO_MARKER "),
                visualTags = visualTags[index],
                contributorTag = "演示数据"
            )
        }
        val facts = listOf(
            FactCheckDraft(FactCategory.PLACE, "演示数据 · 自习地点", "虚构大学城 · 窗边自习咖啡店", sourceClipId = 0L),
            FactCheckDraft(FactCategory.OTHER, "演示数据 · 口述限定范围", SCOPED_FACT_VALUE, sourceClipId = 4L),
            FactCheckDraft(FactCategory.OTHER, "演示数据 · 口述感受", "窗边很适合自习", sourceClipId = 4L)
        )
        // 演示工程自带一份端侧规则生成的章节（标注来源与切分依据），首次打开剪辑台即可看到章节轨与章节卡
        val chapterPlan = ChapterPlannerEngine.plan(
            clips = clipSlotIndices.mapIndexed { index, slotIndex ->
                val spec = specs[slotIndex]
                ChapterClipInput(
                    clipId = index + 1L,
                    orderIndex = index,
                    shotType = spec.type,
                    slotTitle = spec.title,
                    startMs = index * CLIP_DURATION_MS,
                    endMs = (index + 1) * CLIP_DURATION_MS,
                    voiceNote = notes[index],
                    subtitleText = clips[index].subtitleDraft,
                    verifiedFactValues = if (index == 4) listOf(SCOPED_FACT_VALUE) else emptyList()
                )
            },
            style = NarrativeStyle.GUIDE,
            isDemoData = true
        )
        val demoProject = project.copy(chaptersJson = ChapterCodec.encode(chapterPlan.chapters, chapterPlan.engineLabel, false))
        return DemoSeed(demoProject, slots, clips, facts, clipSlotIndices)
    }

    fun materializeFacts(projectId: Long, clipIds: List<Long>): List<FactCheckEntity> =
        listOf(
            FactCheckEntity(projectId = projectId, category = FactCategory.PLACE.name,
                label = "演示数据 · 自习地点", valueText = "虚构大学城 · 窗边自习咖啡店", sourceClipId = clipIds.getOrNull(0)),
            FactCheckEntity(projectId = projectId, category = FactCategory.OTHER.name,
                label = "演示数据 · 口述限定范围", valueText = SCOPED_FACT_VALUE, sourceClipId = clipIds.getOrNull(4)),
            FactCheckEntity(projectId = projectId, category = FactCategory.OTHER.name,
                label = "演示数据 · 口述感受", valueText = "窗边很适合自习", sourceClipId = clipIds.getOrNull(4))
        )

    private data class SlotSpec(val title: String, val type: ShotType, val guidance: String)
}
