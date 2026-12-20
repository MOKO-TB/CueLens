package com.cuelens.app.capsule

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.MemoryClusterEngine
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.CapsuleClip
import com.cuelens.app.model.CapsuleKind
import com.cuelens.app.model.CapsuleReminder
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.SemesterTerm
import com.cuelens.app.model.SemesterWindow
import com.cuelens.app.model.TimeCapsuleDraft
import com.cuelens.app.model.TimeCapsuleDraftEdit
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 时间胶囊 · 回忆重温引擎（纯 Kotlin、离线、确定性启发式；无 Android / Room / 网络依赖）。
 *
 * 聚合依据：
 * 1. **拍摄时间**：往年同月同日（去年今日 / 那年今日）、当前学期（春 2/1–7/31、秋 9/1–次年 1/31）、
 *    同一店铺的多次到访日期、72 小时成组且不超过 10 天的旅行行程；
 * 2. **主题聚类**：复用 [MemoryClusterEngine.discoverMemoryClusters] 自动主题与
 *    [MemoryClusterEngine.buildCustomThemeDiary] 自定义主题日记；
 * 3. **口述线索**：口述场记参与地点名提取、旅行关键词识别、筛选排序加分与入选依据说明；
 * 4. **高画质片段**：按清晰度 40% + 曝光 25% + 稳定 35% 计算画质分，高画质片段在筛选中加分，
 *    低画质片段（清晰 < 38 / 稳定 < 42 / 曝光 < 35）在素材充足时自动让位。
 *
 * 所有结果只在本机计算，不调用大模型 / 云端接口；无 Key 完整可用。聚合不足的类型不会生成空草稿。
 */
object TimeCapsuleEngine {

    const val ENGINE_LABEL: String = TimeCapsuleNaming.ENGINE_LABEL
    const val MAX_CLIPS_PER_CAPSULE = 8
    const val MAX_CLIPS_PER_VISIT = 2
    const val MAX_VISITS_KEPT = 4
    const val MIN_SEMESTER_CLIPS = 2
    const val MIN_TRIP_CLIPS = 2
    const val DEFAULT_MAX_PER_KIND = 3
    const val DEFAULT_MAX_THEME_CLUSTERS = 4

    const val TRIP_GAP_MS = 72L * 60L * 60L * 1000L
    const val TRIP_MAX_SPAN_DAYS = 10L

    // 画质口径与 FrameMetrics / 相册「高质精选」保持一致
    const val HIGH_QUALITY_SHARPNESS = 60
    const val HIGH_QUALITY_STABILITY = 60
    const val HIGH_QUALITY_EXPOSURE = 50
    const val LOW_QUALITY_SHARPNESS = 38
    const val LOW_QUALITY_STABILITY = 42
    const val LOW_QUALITY_EXPOSURE = 35

    const val VOICE_RANK_BONUS = 12
    const val HIGH_QUALITY_RANK_BONUS = 6

    private val WHITESPACE = Regex("\\s+")

    private val GENERIC_LOCATION_HINTS = setOf(
        "相册导入", "局域网接力传回", "照片动态运镜", "AI 风格化定格", "AI风格化定格",
        "未知", "未知地点", "本机", "桌面", "室内", "室外", "家里", "宿舍", "教室", "校园",
        "路上", "当前位置", "随拍", "未标注", "无"
    )

    private val PLACE_SUFFIXES = listOf(
        "咖啡小店", "咖啡馆", "咖啡店", "咖啡", "烘焙店", "甜品店", "蛋糕店", "奶茶店",
        "火锅店", "面馆", "小馆", "餐厅", "饭店", "书店", "食堂", "酒吧", "茶馆",
        "Cafe", "Coffee", "cafe", "coffee", "店", "馆"
    ).sortedByDescending { it.length }

    private val GENERIC_PLACE_KEYS = setOf(
        "店", "馆", "小店", "店铺", "这家", "那家", "这里", "那里", "店里",
        "咖啡", "咖啡小", "咖啡小馆", "咖啡馆", "咖啡店", "餐厅", "饭店", "食堂", "书店", "酒吧", "茶馆",
        "桌面", "室内", "室外", "家里", "宿舍", "教室", "校园", "路上"
    )

    /** 只由通用店类词构成、不含专名的候选（如「咖啡小店」「咖啡馆」），不能作为地点键。 */
    private val PURE_VENUE_TERMS = setOf(
        "咖啡小店", "咖啡小馆", "咖啡馆", "咖啡店", "咖啡", "餐厅", "饭店", "小馆", "面馆",
        "火锅店", "奶茶店", "甜品店", "蛋糕店", "烘焙店", "书店", "食堂", "酒吧", "茶馆",
        "cafe", "coffee", "店", "馆", "小店", "店铺", "店里"
    )

    /** 口述地点候选的前导停用词（按长度从长到短反复剥离）。 */
    private val PLACE_PREFIX_TRIMS = listOf(
        "去年今日", "今天又去", "今天去了", "今天又来", "今天来", "今天去",
        "昨天去了", "昨天去", "上次去了", "上次去", "这次又来", "这次来",
        "第一次来到", "第一次来", "第一次去", "第二次来", "第二次去",
        "再次来到", "再次来", "又去了", "又去", "又来", "再次", "二刷", "三刷",
        "打卡", "去了", "来到", "回到", "路过", "这家", "那家", "一家", "这个", "那个",
        "今天", "昨天", "周末", "上次", "这次", "那天", "当时", "下午", "晚上", "中午", "早上",
        "去年", "今年", "那年", "在", "去", "到", "和", "跟", "又", "再", "来", "了", "趟", "着", "过"
    ).sortedByDescending { it.length }

    private val PLACE_VERB_BOUNDARIES = listOf("去", "到", "在", "来", "逛", "进")

    private val VENUE_REGEX = Regex(
        """([\u4e00-\u9fa5A-Za-z0-9·&]{1,14}(?:咖啡小店|咖啡馆|咖啡店|咖啡|烘焙店|甜品店|蛋糕店|奶茶店|火锅店|面馆|小馆|餐厅|饭店|书店|食堂|酒吧|茶馆|Cafe|Coffee|cafe|coffee))"""
    )

    private val TRAVEL_KEYWORDS = listOf(
        "旅行", "旅游", "出行", "出发", "旅途", "高铁", "火车", "机场", "航班",
        "酒店", "民宿", "景区", "古镇", "海边", "山顶", "爬山", "徒步", "citywalk",
        "漫游", "公园", "博物馆", "美术馆", "老街", "夜市", "露营", "自驾",
        "看海", "周末游", "游记"
    )

    private val TRAVEL_TAGS = listOf("晴空", "日落", "绿植", "户外", "黄昏", "海岸", "山景")

    /** 单个地点线索（来自地点提示或口述中的店名）。 */
    data class PlaceMention(
        val displayName: String,
        val key: String,
        val source: String
    )

    // ---------------------------------------------------------------------
    // 画质与时间基础计算
    // ---------------------------------------------------------------------

    /** 与 FrameMetrics.overallScore 同口径：清晰 40% + 曝光 25% + 稳定 35%。 */
    fun qualityScore(clip: ClipEntity): Int =
        (clip.sharpnessScore * 0.4f + clip.exposureScore * 0.25f + clip.stabilityScore * 0.35f)
            .roundToInt().coerceIn(0, 100)

    /** 高画质：清晰 ≥ 60、稳定 ≥ 60、曝光 ≥ 50（与相册「高质精选」一致并补充曝光门槛）。 */
    fun isHighQuality(clip: ClipEntity): Boolean =
        clip.sharpnessScore >= HIGH_QUALITY_SHARPNESS &&
            clip.stabilityScore >= HIGH_QUALITY_STABILITY &&
            clip.exposureScore >= HIGH_QUALITY_EXPOSURE

    /** 低画质：清晰 < 38 或稳定 < 42 或曝光 < 35（与 FrameMetrics.isLowQuality 一致）。 */
    fun isLowQuality(clip: ClipEntity): Boolean =
        clip.sharpnessScore < LOW_QUALITY_SHARPNESS ||
            clip.stabilityScore < LOW_QUALITY_STABILITY ||
            clip.exposureScore < LOW_QUALITY_EXPOSURE

    fun localDate(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

    /**
     * 计算给定日期所属的当前学期：
     * - 9–12 月：本年 9/1–次年 1/31 秋季学期；
     * - 1 月：上一年 9/1–本年 1/31 秋季学期；
     * - 2–8 月：上一年 9 月开始的学年之春季学期（本年 2/1–7/31；8 月仍视为刚结束的春季学期回顾）。
     */
    fun resolveSemester(date: LocalDate): SemesterWindow {
        val year = date.year
        val month = date.monthValue
        return when {
            month >= 9 -> SemesterWindow(
                academicYearStart = year,
                term = SemesterTerm.AUTUMN,
                startDate = LocalDate.of(year, 9, 1),
                endDate = LocalDate.of(year + 1, 1, 31)
            )
            month == 1 -> SemesterWindow(
                academicYearStart = year - 1,
                term = SemesterTerm.AUTUMN,
                startDate = LocalDate.of(year - 1, 9, 1),
                endDate = LocalDate.of(year, 1, 31)
            )
            else -> SemesterWindow(
                academicYearStart = year - 1,
                term = SemesterTerm.SPRING,
                startDate = LocalDate.of(year, 2, 1),
                endDate = LocalDate.of(year, 7, 31)
            )
        }
    }

    fun isInSemester(date: LocalDate, window: SemesterWindow): Boolean =
        !date.isBefore(window.startDate) && !date.isAfter(window.endDate)

    // ---------------------------------------------------------------------
    // 口述 / 地点 / 旅行线索抽取
    // ---------------------------------------------------------------------

    /** 清理地点提示：去掉演示标记、常见非地点占位词，返回空串表示无有效地点。 */
    fun cleanLocationHint(raw: String): String {
        var text = TimeCapsuleNaming.stripDemoMarkers(raw)
        text = text.trim(' ', '·', '-', '_', '，', ',', '。', '.', '：', ':')
        if (text.isEmpty() || text.length < 2) return ""
        if (text in GENERIC_LOCATION_HINTS) return ""
        return text.replace(WHITESPACE, " ")
    }

    /**
     * 归一化地点键：小写、去空白与通用店类后缀（咖啡馆/咖啡店/咖啡/餐厅/…），让「南山咖啡」与「南山咖啡馆」
     * 归为同一地点。过短或纯通用词返回空串。
     */
    fun canonicalPlaceKey(raw: String): String {
        var text = cleanLocationHint(raw).lowercase(Locale.ROOT).replace(WHITESPACE, "")
        text = text.trim('·', '-', '_', '.', ',', '，', '。', '"', '“', '”', '!', '！')
        if (text.isEmpty()) return ""
        if (text in PURE_VENUE_TERMS) return ""
        var changed = true
        while (changed) {
            changed = false
            for (suffix in PLACE_SUFFIXES) {
                val lower = suffix.lowercase(Locale.ROOT)
                if (text.endsWith(lower) && text.length > lower.length) {
                    val base = text.dropLast(lower.length).trim('·', '-', '_', ' ')
                    if (base.isNotEmpty()) {
                        text = base
                        changed = true
                        break
                    }
                }
            }
        }
        if (text.length < 2) return ""
        if (text in GENERIC_PLACE_KEYS) return ""
        return text
    }

    /** 从地点提示与口述场记中抽取地点线索；口述中抽出的纯通用词（如「这家咖啡馆」）会被丢弃。 */
    fun extractPlaceMentions(clip: ClipEntity): List<PlaceMention> {
        val mentions = mutableListOf<PlaceMention>()
        val loc = cleanLocationHint(clip.locationHint)
        val locKey = canonicalPlaceKey(loc)
        if (locKey.isNotEmpty()) {
            mentions.add(PlaceMention(displayName = loc, key = locKey, source = "地点提示"))
        }
        val voice = TimeCapsuleNaming.stripDemoMarkers(clip.voiceNote)
        if (voice.isNotBlank()) {
            VENUE_REGEX.findAll(voice).forEach { match ->
                val candidate = trimPlaceCandidate(match.groupValues[1])
                val key = canonicalPlaceKey(candidate)
                if (key.isNotEmpty() && mentions.none { it.key == key }) {
                    mentions.add(PlaceMention(displayName = candidate, key = key, source = "口述线索"))
                }
            }
        }
        return mentions
    }

    private fun trimPlaceCandidate(raw: String): String {
        var text = raw.trim().trim('·', '-', '_', '，', ',', '。', '.')
        // 取最后一个动词 / 介词之后的片段作为候选（「和朋友去南山咖啡」→「南山咖啡」）
        val lastBoundary = PLACE_VERB_BOUNDARIES.map { text.lastIndexOf(it) }.maxOrNull() ?: -1
        if (lastBoundary >= 0 && lastBoundary + 1 < text.length) {
            val tail = text.substring(lastBoundary + 1)
            if (canonicalPlaceKey(tail).isNotEmpty()) {
                text = tail
            }
        }
        var changed = true
        while (changed) {
            changed = false
            for (prefix in PLACE_PREFIX_TRIMS) {
                if (text.startsWith(prefix) && text.length > prefix.length) {
                    text = text.removePrefix(prefix)
                    changed = true
                    break
                }
            }
        }
        return text.trim()
    }

    /** 抽取旅行线索：口述 / 地点中的旅行关键词 + 画面标签里的户外 / 风景标签。 */
    fun travelSignals(clip: ClipEntity): List<String> {
        val signals = mutableListOf<String>()
        val voice = TimeCapsuleNaming.stripDemoMarkers(clip.voiceNote)
        val location = cleanLocationHint(clip.locationHint)
        val combined = "$voice $location"
        TRAVEL_KEYWORDS.forEach { keyword ->
            if (combined.contains(keyword, ignoreCase = true)) {
                signals.add("关键词「$keyword」")
            }
        }
        val tags = clip.visualTags.split(',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }
        TRAVEL_TAGS.forEach { tag ->
            if (tags.any { it.contains(tag) }) {
                signals.add("画面标签「$tag」")
            }
        }
        return signals.distinct()
    }

    /** 演示片段判定：所在工程为演示工程，或带有程序生成演示素材 / 演示数据标记。 */
    fun isDemoClip(clip: ClipEntity, demoProjectIds: Set<Long> = emptySet()): Boolean {
        if (clip.projectId in demoProjectIds) return true
        if (clip.engineTag.contains("演示数据") || clip.engineTag.contains("程序生成演示素材")) return true
        if (clip.voiceNote.contains("演示数据")) return true
        if (clip.visualTags.contains("演示数据")) return true
        if (clip.contributorTag.contains("演示数据")) return true
        return false
    }

    // ---------------------------------------------------------------------
    // 聚合入口
    // ---------------------------------------------------------------------

    /**
     * 自动发现全部回忆胶囊，顺序稳定：
     * 去年今日 → 本学期回顾 → 同店二刷 → 旅行重温 → MemoryClusterEngine 主题聚类 →（无结果时）高画质精选。
     */
    fun generateCapsules(
        allClips: List<ClipEntity>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        demoProjectIds: Set<Long> = emptySet(),
        maxPerKind: Int = DEFAULT_MAX_PER_KIND,
        maxThemeClusters: Int = DEFAULT_MAX_THEME_CLUSTERS
    ): List<TimeCapsuleDraft> {
        val valid = prepareValidClips(allClips)
        if (valid.isEmpty()) return emptyList()
        val today = localDate(nowMs, zone)
        val perKind = maxPerKind.coerceAtLeast(1)
        val result = mutableListOf<TimeCapsuleDraft>()

        buildOnThisDayCapsules(valid, today, zone, demoProjectIds)?.let { result.add(it) }
        buildSemesterCapsule(valid, today, zone, demoProjectIds)?.let { result.add(it) }
        result.addAll(buildRevisitCapsules(valid, zone, demoProjectIds, perKind))
        result.addAll(buildTripCapsules(valid, zone, demoProjectIds, perKind))
        result.addAll(buildThemeClusterCapsules(valid, zone, demoProjectIds, maxThemeClusters.coerceAtLeast(0)))
        if (result.isEmpty()) {
            buildHighlightCapsule(valid, zone, demoProjectIds)?.let { result.add(it) }
        }
        return result
    }

    /**
     * 自定义主题胶囊：复用 [MemoryClusterEngine.buildCustomThemeDiary]（主题日记），
     * 返回可直接预览/编辑的 [TimeCapsuleDraft]。主题为空或无可用素材时返回 null。
     */
    fun buildCustomThemeCapsule(
        themeQuery: String,
        allClips: List<ClipEntity>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        demoProjectIds: Set<Long> = emptySet()
    ): TimeCapsuleDraft? {
        val clean = themeQuery.trim()
        if (clean.isEmpty()) return null
        val valid = prepareValidClips(allClips)
        if (valid.isEmpty()) return null
        val cluster = MemoryClusterEngine.buildCustomThemeDiary(clean, valid) ?: return null
        val byId = valid.associateBy { it.id }
        val chosen = cluster.clipIds.mapNotNull { byId[it] }.distinctBy { it.id }.sortedBy { it.capturedAt }
        if (chosen.isEmpty()) return null
        val compactQuery = clean.take(14)
        val metas = chosen.mapIndexed { index, clip ->
            buildClipMeta(
                clip = clip,
                orderIndex = index,
                roleLabel = "主题日记",
                reason = "MemoryClusterEngine 主题日记「$compactQuery」命中" + qualitySuffix(clip),
                demoProjectIds = demoProjectIds,
                zone = zone
            )
        }
        val isDemo = metas.any { it.isDemo }
        val title = cluster.title
        val dates = chosen.map { localDate(it.capturedAt, zone) }
        val dateRange = TimeCapsuleNaming.formatDateRangeLabel(dates)
        val total = metas.sumOf { it.durationMs }
        val profile = themeProfile(cluster.id, clean)
        val reasons = buildList {
            add("复用 MemoryClusterEngine.buildCustomThemeDiary：围绕「$compactQuery」匹配 ${chosen.size} 段素材")
            add("口述 / 视觉标签强相关与高画质片段优先，按拍摄时间排列")
            if (isDemo) add("含程序生成的演示数据片段（非真实拍摄）")
        }
        return TimeCapsuleDraft(
            id = "theme_query_${stableKeyPart(clean.lowercase(Locale.ROOT))}",
            kind = CapsuleKind.THEME_QUERY,
            title = title,
            subtitle = cluster.tagSummary.ifBlank { "主题日记 · ${chosen.size} 段关联素材" },
            themePrompt = cluster.themePrompt,
            dateRangeLabel = dateRange,
            periodLabel = "主题日记",
            clips = metas,
            reasons = reasons,
            isDemo = isDemo,
            suggestedStyle = profile.first,
            suggestedBgm = profile.second,
            suggestedLut = profile.third,
            suggestedTransition = ClipTransition.CROSS_DISSOLVE,
            suggestedTargetDurationSec = 30,
            openingTitleDefault = TimeCapsuleNaming.defaultOpeningTitle(CapsuleKind.THEME_QUERY, title, isDemo),
            openingSubtitleDefault = TimeCapsuleNaming.defaultOpeningSubtitle(
                CapsuleKind.THEME_QUERY, dateRange, metas.size, total
            ),
            engineLabel = ENGINE_LABEL
        )
    }

    /**
     * 把用户编辑后的预览结果固化为创建草稿指令：规范化标题 / 片头文案（演示数据强制保留标注）、
     * 过滤非法片段并重排 orderIndex。若 [orderedClipIds] 全部无效，则回退为原胶囊全部片段。
     */
    fun buildEdit(
        draft: TimeCapsuleDraft,
        title: String,
        openingTitle: String,
        openingSubtitle: String,
        orderedClipIds: List<Long>
    ): TimeCapsuleDraftEdit {
        val metaById = draft.clips.associateBy { it.clipId }
        val chosen = orderedClipIds.distinct().mapNotNull { metaById[it] }
            .ifEmpty { draft.clips }
            .mapIndexed { index, meta -> meta.copy(orderIndex = index) }
        val isDemo = chosen.any { it.isDemo }
        val normalizedTitle = TimeCapsuleNaming.normalizeProjectTitle(title, draft.title, isDemo)
        val fallbackOpeningTitle = TimeCapsuleNaming.defaultOpeningTitle(draft.kind, normalizedTitle, isDemo)
        val finalOpeningTitle = openingTitle.trim().let { raw ->
            when {
                raw.isEmpty() -> fallbackOpeningTitle
                isDemo && !raw.startsWith("演示数据") -> TimeCapsuleNaming.truncateWithEllipsis(
                    TimeCapsuleNaming.DEMO_PREFIX + raw, TimeCapsuleNaming.TITLE_CARD_MAX_TITLE
                )
                else -> TimeCapsuleNaming.truncateWithEllipsis(raw, TimeCapsuleNaming.TITLE_CARD_MAX_TITLE)
            }
        }
        val finalOpeningSubtitle = openingSubtitle.trim().let { raw ->
            if (raw.isEmpty()) {
                draft.openingSubtitleDefault.ifBlank {
                    TimeCapsuleNaming.defaultOpeningSubtitle(
                        draft.kind, draft.dateRangeLabel, chosen.size, chosen.sumOf { it.durationMs }
                    )
                }
            } else {
                TimeCapsuleNaming.truncateWithEllipsis(raw, TimeCapsuleNaming.TITLE_CARD_MAX_SUBTITLE)
            }
        }
        return TimeCapsuleDraftEdit(
            capsuleId = draft.id,
            kind = draft.kind,
            title = normalizedTitle,
            openingTitle = finalOpeningTitle,
            openingSubtitle = TimeCapsuleNaming.truncateWithEllipsis(
                finalOpeningSubtitle, TimeCapsuleNaming.TITLE_CARD_MAX_SUBTITLE
            ),
            themePrompt = draft.themePrompt,
            orderedClips = chosen,
            reasons = draft.reasons,
            isDemo = isDemo,
            suggestedStyle = draft.suggestedStyle,
            suggestedBgm = draft.suggestedBgm,
            suggestedLut = draft.suggestedLut,
            suggestedTransition = draft.suggestedTransition,
            targetDurationSec = draft.suggestedTargetDurationSec,
            engineLabel = draft.engineLabel.ifBlank { ENGINE_LABEL }
        )
    }

    /** 应用内回忆提醒：优先提示「去年今日」，否则汇总可重温胶囊数量；无胶囊返回 null。 */
    fun buildReminder(capsules: List<TimeCapsuleDraft>): CapsuleReminder? {
        if (capsules.isEmpty()) return null
        val onThisDay = capsules.firstOrNull { it.kind == CapsuleKind.ON_THIS_DAY }
        val includesDemo = capsules.any { it.isDemo }
        val demoNote = if (includesDemo) "（含演示数据）" else ""
        return if (onThisDay != null) {
            CapsuleReminder(
                title = "时间胶囊 · 去年今日有回忆可重温",
                body = "本地提醒（应用内）：找到 ${onThisDay.clips.size} 段往年同期素材，共 ${capsules.size} 个胶囊可预览、编辑并生成草稿$demoNote。",
                capsuleCount = capsules.size,
                hasOnThisDay = true,
                includesDemoData = includesDemo,
                highlightCapsuleId = onThisDay.id
            )
        } else {
            CapsuleReminder(
                title = "时间胶囊 · 发现 ${capsules.size} 个回忆可重温",
                body = "本地提醒（应用内）：按拍摄时间、主题聚类、口述线索与画质聚合，可预览编辑后生成草稿或导出$demoNote。",
                capsuleCount = capsules.size,
                hasOnThisDay = false,
                includesDemoData = includesDemo,
                highlightCapsuleId = null
            )
        }
    }

    // ---------------------------------------------------------------------
    // 四类时段 / 主题聚合
    // ---------------------------------------------------------------------

    private fun buildOnThisDayCapsules(
        valid: List<ClipEntity>,
        today: LocalDate,
        zone: ZoneId,
        demoProjectIds: Set<Long>
    ): TimeCapsuleDraft? {
        val byYear = valid.mapNotNull { clip ->
            val date = localDate(clip.capturedAt, zone)
            if (date.monthValue == today.monthValue && date.dayOfMonth == today.dayOfMonth && date.year < today.year) {
                date.year to clip
            } else {
                null
            }
        }.groupBy({ it.first }, { it.second })
        if (byYear.isEmpty()) return null
        val nearestYear = byYear.keys.max()
        val pool = byYear[nearestYear].orEmpty()
        val chosen = selectTopChronological(pool, MAX_CLIPS_PER_CAPSULE, minCountForFallback = 1)
        if (chosen.isEmpty()) return null
        val yearsAgo = today.year - nearestYear
        val date = LocalDate.of(nearestYear, today.monthValue, today.dayOfMonth)
        val title = TimeCapsuleNaming.onThisDayTitle(date, yearsAgo)
        val dates = chosen.map { localDate(it.capturedAt, zone) }
        val dateRange = TimeCapsuleNaming.formatDateRangeLabel(dates)
        val roleLabel = if (yearsAgo == 1) "去年今日" else "${yearsAgo}年前"
        val metas = chosen.mapIndexed { index, clip ->
            buildClipMeta(
                clip = clip,
                orderIndex = index,
                roleLabel = roleLabel,
                reason = "$yearsAgo 年前的今天（${TimeCapsuleNaming.formatMonthDay(date)}）拍摄" + qualitySuffix(clip),
                demoProjectIds = demoProjectIds,
                zone = zone
            )
        }
        val isDemo = metas.any { it.isDemo }
        val total = metas.sumOf { it.durationMs }
        val highCount = chosen.count { isHighQuality(it) }
        val voiceCount = chosen.count { it.voiceNote.isNotBlank() }
        val subtitle = if (yearsAgo == 1) {
            "去年今天拍下的 ${chosen.size} 段素材，按原拍摄时间重温"
        } else {
            "$yearsAgo 年前今天拍下的 ${chosen.size} 段素材，按原拍摄时间重温"
        }
        val reasons = buildList {
            add("拍摄日期匹配：${yearsAgo} 年前的今天（${date.year}年${TimeCapsuleNaming.formatMonthDay(date)}）")
            add("优先保留口述线索与高画质片段（$voiceCount 段含口述 · $highCount 段高画质），按拍摄时间排列")
            if (isDemo) add("含程序生成的演示数据片段（非真实拍摄）")
        }
        return TimeCapsuleDraft(
            id = "on_this_day_${nearestYear}_${String.format(Locale.US, "%02d%02d", today.monthValue, today.dayOfMonth)}",
            kind = CapsuleKind.ON_THIS_DAY,
            title = title,
            subtitle = subtitle,
            themePrompt = "重温 $yearsAgo 年前今天（${date.year}年${TimeCapsuleNaming.formatMonthDay(date)}）的 ${chosen.size} 段素材，以原始拍摄时间排序，串联口述线索与高画质片段生成回忆成片草稿",
            dateRangeLabel = dateRange,
            periodLabel = roleLabel,
            clips = metas,
            reasons = reasons,
            isDemo = isDemo,
            suggestedStyle = NarrativeStyle.DIARY,
            suggestedBgm = BgmTrack.CITY_CHILL,
            suggestedLut = ColorLutPreset.FILM_DAILY,
            suggestedTransition = ClipTransition.CROSS_DISSOLVE,
            suggestedTargetDurationSec = 30,
            openingTitleDefault = TimeCapsuleNaming.defaultOpeningTitle(CapsuleKind.ON_THIS_DAY, title, isDemo),
            openingSubtitleDefault = TimeCapsuleNaming.defaultOpeningSubtitle(
                CapsuleKind.ON_THIS_DAY, dateRange, metas.size, total
            ),
            engineLabel = ENGINE_LABEL
        )
    }

    private fun buildSemesterCapsule(
        valid: List<ClipEntity>,
        today: LocalDate,
        zone: ZoneId,
        demoProjectIds: Set<Long>
    ): TimeCapsuleDraft? {
        val window = resolveSemester(today)
        val inWindow = valid.filter { isInSemester(localDate(it.capturedAt, zone), window) }
        if (inWindow.size < MIN_SEMESTER_CLIPS) return null
        val chosen = selectTopChronological(inWindow, MAX_CLIPS_PER_CAPSULE, minCountForFallback = MIN_SEMESTER_CLIPS)
        if (chosen.size < MIN_SEMESTER_CLIPS) return null
        val title = TimeCapsuleNaming.semesterTitle(window)
        val dates = chosen.map { localDate(it.capturedAt, zone) }
        val dateRange = TimeCapsuleNaming.formatDateRangeLabel(dates)
        val metas = chosen.mapIndexed { index, clip ->
            buildClipMeta(
                clip = clip,
                orderIndex = index,
                roleLabel = "本学期",
                reason = "当前学期（${window.shortLabel}）内拍摄" + qualitySuffix(clip),
                demoProjectIds = demoProjectIds,
                zone = zone
            )
        }
        val isDemo = metas.any { it.isDemo }
        val total = metas.sumOf { it.durationMs }
        val highCount = chosen.count { isHighQuality(it) }
        val voiceCount = chosen.count { it.voiceNote.isNotBlank() }
        val reasons = buildList {
            add("时段匹配：${window.fullLabel}（${window.dateRangeLabel}）")
            add("学期内共 ${inWindow.size} 段素材，优选 ${chosen.size} 段（$voiceCount 段含口述 · $highCount 段高画质），按拍摄时间排列")
            if (isDemo) add("含程序生成的演示数据片段（非真实拍摄）")
        }
        return TimeCapsuleDraft(
            id = "semester_${window.startDate}_${window.term.name.lowercase(Locale.ROOT)}",
            kind = CapsuleKind.SEMESTER_REVIEW,
            title = title,
            subtitle = "${window.fullLabel} · ${chosen.size} 段精选 · ${TimeCapsuleNaming.formatDuration(total)}",
            themePrompt = "回顾 ${window.fullLabel}（${window.dateRangeLabel}）的校园与生活片段，按拍摄时间串联口述线索与高画质画面，生成本学期回忆成片草稿",
            dateRangeLabel = dateRange,
            periodLabel = window.shortLabel,
            clips = metas,
            reasons = reasons,
            isDemo = isDemo,
            suggestedStyle = NarrativeStyle.DIARY,
            suggestedBgm = BgmTrack.CITY_CHILL,
            suggestedLut = ColorLutPreset.FILM_DAILY,
            suggestedTransition = ClipTransition.CROSS_DISSOLVE,
            suggestedTargetDurationSec = 35,
            openingTitleDefault = TimeCapsuleNaming.defaultOpeningTitle(CapsuleKind.SEMESTER_REVIEW, title, isDemo),
            openingSubtitleDefault = TimeCapsuleNaming.defaultOpeningSubtitle(
                CapsuleKind.SEMESTER_REVIEW, dateRange, metas.size, total
            ),
            engineLabel = ENGINE_LABEL
        )
    }

    private data class PlaceGroup(
        val key: String,
        val firstDisplayName: String,
        val displayCounts: MutableMap<String, Int> = mutableMapOf(),
        val clips: MutableList<ClipEntity> = mutableListOf()
    )

    private fun buildRevisitCapsules(
        valid: List<ClipEntity>,
        zone: ZoneId,
        demoProjectIds: Set<Long>,
        maxPerKind: Int
    ): List<TimeCapsuleDraft> {
        val groups = linkedMapOf<String, PlaceGroup>()
        valid.sortedWith(compareBy<ClipEntity> { it.capturedAt }.thenBy { it.id }).forEach { clip ->
            // 每段素材只归入一个主要地点：优先地点提示，缺失时再用口述中的第一个店名，
            // 避免同一段素材因「地点提示 + 口述别名」同时落入两个地点组而产生重复的二刷胶囊。
            val mentions = extractPlaceMentions(clip)
            val primary = mentions.firstOrNull { it.source == "地点提示" } ?: mentions.firstOrNull()
            if (primary != null) {
                val group = groups.getOrPut(primary.key) { PlaceGroup(primary.key, primary.displayName) }
                group.displayCounts[primary.displayName] = (group.displayCounts[primary.displayName] ?: 0) + 1
                if (group.clips.none { it.id == clip.id }) group.clips.add(clip)
            }
        }
        data class RevisitCandidate(
            val draft: TimeCapsuleDraft,
            val latestAtMs: Long,
            val visitCount: Int
        )
        val candidates = mutableListOf<RevisitCandidate>()
        groups.values.forEach { group ->
            val groupClips = group.clips.distinctBy { it.id }.sortedWith(compareBy<ClipEntity> { it.capturedAt }.thenBy { it.id })
            if (groupClips.isEmpty()) return@forEach
            // 整组都带旅行信号的连续行程目的地不当作「同店二刷」（避免把海边小城两日游误标为同一店铺）
            if (groupClips.all { travelSignals(it).isNotEmpty() }) return@forEach
            val visits = groupClips
                .groupBy { localDate(it.capturedAt, zone) }
                .entries
                .sortedBy { it.key }
            if (visits.size < 2) return@forEach
            val displayName = group.displayCounts.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Int>> { it.value }
                        .thenByDescending { it.key.length }
                        .thenBy { it.key }
                )
                .firstOrNull()?.key
                ?.ifBlank { group.firstDisplayName }
                ?: group.firstDisplayName
            val keptVisits = if (visits.size <= MAX_VISITS_KEPT) {
                visits
            } else {
                listOf(visits.first()) + visits.takeLast(MAX_VISITS_KEPT - 1)
            }
            val picked = mutableListOf<Pair<ClipEntity, String>>()
            keptVisits.forEach { entry ->
                val visitIndex = visits.indexOfFirst { it.key == entry.key }
                val role = visitRoleLabel(visitIndex)
                val top = selectTopChronological(entry.value, MAX_CLIPS_PER_VISIT, minCountForFallback = 1)
                top.forEach { clip -> picked.add(clip to role) }
            }
            if (picked.isEmpty()) return@forEach
            val chosen = picked.take(MAX_CLIPS_PER_CAPSULE)
            val firstDate = visits.first().key
            val lastDate = visits.last().key
            val allDates = visits.map { it.key }
            val dateRange = TimeCapsuleNaming.formatDateRangeLabel(allDates)
            val spanDays = ChronoUnit.DAYS.between(firstDate, lastDate)
            val metas = chosen.mapIndexed { index, (clip, role) ->
                val clipDate = localDate(clip.capturedAt, zone)
                buildClipMeta(
                    clip = clip,
                    orderIndex = index,
                    roleLabel = role,
                    reason = "$role（${TimeCapsuleNaming.formatDate(clipDate)}）到访" + qualitySuffix(clip),
                    demoProjectIds = demoProjectIds,
                    zone = zone
                )
            }
            val isDemo = metas.any { it.isDemo }
            val total = metas.sumOf { it.durationMs }
            val title = TimeCapsuleNaming.revisitTitle(displayName)
            val subtitle = if (visits.size == 2) {
                "首访 ${TimeCapsuleNaming.formatDate(firstDate)} vs 二刷 ${TimeCapsuleNaming.formatDate(lastDate)} · 相隔 $spanDays 天"
            } else {
                "首访 ${TimeCapsuleNaming.formatDate(firstDate)} vs 第 ${visits.size} 次到访 ${TimeCapsuleNaming.formatDate(lastDate)} · 相隔 $spanDays 天 · 共 ${visits.size} 次到访"
            }
            val reasons = buildList {
                add("地点聚合：$displayName（归一化键：${group.key}，来源：${extractPlaceMentions(groupClips.first()).joinToString("/") { it.source }.ifBlank { "地点提示" }}）")
                add("到访日期：首访 ${TimeCapsuleNaming.formatDate(firstDate)} → 最新 ${TimeCapsuleNaming.formatDate(lastDate)}（相隔 $spanDays 天，共 ${visits.size} 次到访）")
                add("每次到访最多保留 $MAX_CLIPS_PER_VISIT 段代表片段，按首访→二刷时间顺序排列，便于对比")
                if (isDemo) add("含程序生成的演示数据片段（非真实拍摄）")
            }
            val draft = TimeCapsuleDraft(
                id = "revisit_${stableKeyPart(group.key)}_${firstDate}_${lastDate}",
                kind = CapsuleKind.SAME_PLACE_REVISIT,
                title = title,
                subtitle = subtitle,
                themePrompt = "对比重温「$displayName」的首访与后续到访：按到访日期排序，保留每次到访的口述线索与高画质代表片段，生成同店二刷对比成片草稿",
                dateRangeLabel = dateRange,
                periodLabel = "共 ${visits.size} 次到访",
                clips = metas,
                reasons = reasons,
                isDemo = isDemo,
                suggestedStyle = NarrativeStyle.GUIDE,
                suggestedBgm = BgmTrack.CAFE_LOFI,
                suggestedLut = ColorLutPreset.CAFE_WARM,
                suggestedTransition = ClipTransition.FADE_BLACK,
                suggestedTargetDurationSec = 30,
                openingTitleDefault = TimeCapsuleNaming.defaultOpeningTitle(CapsuleKind.SAME_PLACE_REVISIT, title, isDemo),
                openingSubtitleDefault = TimeCapsuleNaming.defaultOpeningSubtitle(
                    CapsuleKind.SAME_PLACE_REVISIT, dateRange, metas.size, total, visits.size
                ),
                engineLabel = ENGINE_LABEL
            )
            candidates.add(
                RevisitCandidate(
                    draft = draft,
                    latestAtMs = chosen.maxOf { it.first.capturedAt },
                    visitCount = visits.size
                )
            )
        }
        return candidates
            .sortedWith(
                compareByDescending<RevisitCandidate> { it.visitCount }
                    .thenByDescending { it.latestAtMs }
                    .thenBy { it.draft.id }
            )
            .take(maxPerKind)
            .map { it.draft }
    }

    private fun visitRoleLabel(visitIndex: Int): String = when (visitIndex) {
        0 -> "首访"
        1 -> "二刷"
        2 -> "三刷"
        else -> "第 ${visitIndex + 1} 次到访"
    }

    private data class TripSession(
        val startMs: Long,
        val endMs: Long,
        val windowStartMs: Long,
        val windowEndMs: Long,
        val signals: List<String>
    )

    private fun buildTripCapsules(
        valid: List<ClipEntity>,
        zone: ZoneId,
        demoProjectIds: Set<Long>,
        maxPerKind: Int
    ): List<TimeCapsuleDraft> {
        val signalById = valid.associate { it.id to travelSignals(it) }
        val signalClips = valid.filter { (signalById[it.id]?.size ?: 0) > 0 }
            .sortedWith(compareBy<ClipEntity> { it.capturedAt }.thenBy { it.id })
        if (signalClips.isEmpty()) return emptyList()

        val rawSessions = mutableListOf<MutableList<ClipEntity>>()
        signalClips.forEach { clip ->
            val current = rawSessions.lastOrNull()
            if (current != null) {
                val sessionStartDate = localDate(current.first().capturedAt, zone)
                val clipDate = localDate(clip.capturedAt, zone)
                val spanDays = ChronoUnit.DAYS.between(sessionStartDate, clipDate)
                val gapMs = clip.capturedAt - current.last().capturedAt
                if (gapMs <= TRIP_GAP_MS && spanDays <= TRIP_MAX_SPAN_DAYS) {
                    current.add(clip)
                    return@forEach
                }
            }
            rawSessions.add(mutableListOf(clip))
        }

        val drafts = mutableListOf<Pair<TripSession, TimeCapsuleDraft>>()
        rawSessions.forEach { sessionSignals ->
            val startDate = localDate(sessionSignals.first().capturedAt, zone)
            val endDate = localDate(sessionSignals.last().capturedAt, zone)
            val windowStart = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
            val windowEnd = endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val sessionClips = valid.filter { it.capturedAt in windowStart until windowEnd }
                .sortedWith(compareBy<ClipEntity> { it.capturedAt }.thenBy { it.id })
            if (sessionClips.size < MIN_TRIP_CLIPS) return@forEach
            val chosen = selectTopChronological(sessionClips, MAX_CLIPS_PER_CAPSULE, minCountForFallback = MIN_TRIP_CLIPS)
            if (chosen.size < MIN_TRIP_CLIPS) return@forEach
            val windowDates = sessionClips.map { localDate(it.capturedAt, zone) }
            val windowRange = TimeCapsuleNaming.formatDateRangeLabel(windowDates)
            val allSignals = sessionSignals.flatMap { signalById[it.id].orEmpty() }.distinct()
            val destination = pickTripDestination(sessionClips)
            val chosenStart = localDate(chosen.first().capturedAt, zone)
            val chosenEnd = localDate(chosen.last().capturedAt, zone)
            val dayCount = (ChronoUnit.DAYS.between(chosenStart, chosenEnd) + 1L).coerceAtLeast(1L)
            val title = TimeCapsuleNaming.tripTitle(destination, chosenStart)
            val dateRange = TimeCapsuleNaming.formatDateRangeLabel(chosen.map { localDate(it.capturedAt, zone) })
            val metas = chosen.mapIndexed { index, clip ->
                val clipSignals = signalById[clip.id].orEmpty()
                val signalNote = clipSignals.firstOrNull()?.let { " · $it" } ?: " · 行程窗口内补充片段"
                buildClipMeta(
                    clip = clip,
                    orderIndex = index,
                    roleLabel = "旅途",
                    reason = "行程窗口（$windowRange）内拍摄$signalNote" + qualitySuffix(clip),
                    demoProjectIds = demoProjectIds,
                    zone = zone
                )
            }
            val isDemo = metas.any { it.isDemo }
            val total = metas.sumOf { it.durationMs }
            val subtitle = if (dayCount <= 1L) {
                "一日漫游 · ${chosen.size} 段素材 · ${TimeCapsuleNaming.formatDuration(total)}"
            } else {
                "$dayCount 天行程 · ${chosen.size} 段素材 · ${TimeCapsuleNaming.formatDuration(total)}"
            }
            val signalPreview = allSignals.take(4).joinToString("、")
            val signalMore = if (allSignals.size > 4) " 等 ${allSignals.size} 条线索" else ""
            val reasons = buildList {
                add("出行时段聚合：$windowRange（${dayCount.coerceAtLeast(1L)} 天，72 小时内成组、行程上限 $TRIP_MAX_SPAN_DAYS 天）")
                add("旅行线索：${signalPreview.ifBlank { "行程内片段聚合" }}$signalMore")
                add("从该行程 ${sessionClips.size} 段素材中优选 ${chosen.size} 段（口述线索与高画质优先）")
                if (isDemo) add("含程序生成的演示数据片段（非真实拍摄）")
            }
            val periodLabel = "${dayCount.coerceAtLeast(1L)} 天行程"
            val session = TripSession(
                startMs = chosen.first().capturedAt,
                endMs = chosen.last().capturedAt,
                windowStartMs = windowStart,
                windowEndMs = windowEnd,
                signals = allSignals
            )
            val draft = TimeCapsuleDraft(
                id = "trip_${chosenStart}_${chosenEnd}_${stableKeyPart(destination.ifBlank { "trip" })}",
                kind = CapsuleKind.TRIP_REVISIT,
                title = title,
                subtitle = subtitle,
                themePrompt = "重温 $windowRange${if (destination.isNotBlank()) "「$destination」" else ""}的旅行：按拍摄时间串联沿途风景、口述见闻与高画质片段，生成旅行回忆成片草稿",
                dateRangeLabel = dateRange,
                periodLabel = periodLabel,
                clips = metas,
                reasons = reasons,
                isDemo = isDemo,
                suggestedStyle = NarrativeStyle.DIARY,
                suggestedBgm = BgmTrack.CITY_CHILL,
                suggestedLut = ColorLutPreset.FILM_DAILY,
                suggestedTransition = ClipTransition.CROSS_DISSOLVE,
                suggestedTargetDurationSec = 40,
                openingTitleDefault = TimeCapsuleNaming.defaultOpeningTitle(CapsuleKind.TRIP_REVISIT, title, isDemo),
                openingSubtitleDefault = TimeCapsuleNaming.defaultOpeningSubtitle(
                    CapsuleKind.TRIP_REVISIT, dateRange, metas.size, total
                ),
                engineLabel = ENGINE_LABEL
            )
            drafts.add(session to draft)
        }
        return drafts
            .sortedWith(compareByDescending<Pair<TripSession, TimeCapsuleDraft>> { it.first.endMs }.thenBy { it.second.id })
            .take(maxPerKind)
            .map { it.second }
    }

    private fun pickTripDestination(clips: List<ClipEntity>): String {
        val counts = clips.mapNotNull { cleanLocationHint(it.locationHint) }
            .groupingBy { it }
            .eachCount()
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .firstOrNull()?.key
            .orEmpty()
    }

    private fun buildThemeClusterCapsules(
        valid: List<ClipEntity>,
        zone: ZoneId,
        demoProjectIds: Set<Long>,
        maxClusters: Int
    ): List<TimeCapsuleDraft> {
        if (maxClusters <= 0) return emptyList()
        val clusters = MemoryClusterEngine.discoverMemoryClusters(valid)
        if (clusters.isEmpty()) return emptyList()
        val byId = valid.associateBy { it.id }
        val drafts = mutableListOf<TimeCapsuleDraft>()
        clusters.forEach { cluster ->
            if (drafts.size >= maxClusters) return@forEach
            val chosen = cluster.clipIds.mapNotNull { byId[it] }.distinctBy { it.id }.sortedBy { it.capturedAt }
            if (chosen.isEmpty()) return@forEach
            val title = TimeCapsuleNaming.themeClusterTitle(
                rawTitle = cluster.title,
                fallbackTitle = cluster.tagSummary.ifBlank { "主题聚类" }
            )
            val metas = chosen.mapIndexed { index, clip ->
                buildClipMeta(
                    clip = clip,
                    orderIndex = index,
                    roleLabel = "主题命中",
                    reason = "MemoryClusterEngine 主题「${cluster.tagSummary}」命中" + qualitySuffix(clip),
                    demoProjectIds = demoProjectIds,
                    zone = zone
                )
            }
            val isDemo = metas.any { it.isDemo }
            val dateRange = TimeCapsuleNaming.formatDateRangeLabel(chosen.map { localDate(it.capturedAt, zone) })
            val total = metas.sumOf { it.durationMs }
            val profile = themeProfile(cluster.id, "${cluster.tagSummary} ${cluster.title} ${cluster.themePrompt}")
            val reasons = buildList {
                add("复用 MemoryClusterEngine.discoverMemoryClusters：${cluster.title}")
                add("主题线索：${cluster.tagSummary}；按拍摄时间排列 ${chosen.size} 段素材")
                if (isDemo) add("含程序生成的演示数据片段（非真实拍摄）")
            }
            drafts.add(
                TimeCapsuleDraft(
                    id = "theme_${cluster.id}",
                    kind = CapsuleKind.THEME_CLUSTER,
                    title = title,
                    subtitle = cluster.tagSummary.ifBlank { cluster.themePrompt },
                    themePrompt = cluster.themePrompt,
                    dateRangeLabel = dateRange,
                    periodLabel = "",
                    clips = metas,
                    reasons = reasons,
                    isDemo = isDemo,
                    suggestedStyle = profile.first,
                    suggestedBgm = profile.second,
                    suggestedLut = profile.third,
                    suggestedTransition = ClipTransition.CROSS_DISSOLVE,
                    suggestedTargetDurationSec = 30,
                    openingTitleDefault = TimeCapsuleNaming.defaultOpeningTitle(CapsuleKind.THEME_CLUSTER, title, isDemo),
                    openingSubtitleDefault = TimeCapsuleNaming.defaultOpeningSubtitle(
                        CapsuleKind.THEME_CLUSTER, dateRange, metas.size, total
                    ),
                    engineLabel = ENGINE_LABEL
                )
            )
        }
        return drafts
    }

    private fun buildHighlightCapsule(
        valid: List<ClipEntity>,
        zone: ZoneId,
        demoProjectIds: Set<Long>
    ): TimeCapsuleDraft? {
        val chosen = selectTopChronological(valid, maxCount = 5, minCountForFallback = 1)
        if (chosen.isEmpty()) return null
        val title = "高画质精选 · 最近的生活碎片"
        val metas = chosen.mapIndexed { index, clip ->
            buildClipMeta(
                clip = clip,
                orderIndex = index,
                roleLabel = "高画质",
                reason = "高画质 / 口述线索优先拾遗" + qualitySuffix(clip),
                demoProjectIds = demoProjectIds,
                zone = zone
            )
        }
        val isDemo = metas.any { it.isDemo }
        val dateRange = TimeCapsuleNaming.formatDateRangeLabel(chosen.map { localDate(it.capturedAt, zone) })
        val total = metas.sumOf { it.durationMs }
        val reasons = buildList {
            add("未命中去年今日 / 本学期 / 同店二刷 / 旅行重温 / 主题聚类，改按画质分与口述线索优先拾遗")
            add("从 ${valid.size} 段素材中精选 ${chosen.size} 段，按拍摄时间排列")
            if (isDemo) add("含程序生成的演示数据片段（非真实拍摄）")
        }
        return TimeCapsuleDraft(
            id = "highlight_${chosen.first().id}_${chosen.last().id}",
            kind = CapsuleKind.HIGHLIGHT_REEL,
            title = title,
            subtitle = "画质分与口述线索优先 · 按拍摄时间排列",
            themePrompt = "将近期高画质与含口述线索的生活碎片整理成阶段回忆成片草稿",
            dateRangeLabel = dateRange,
            periodLabel = "高画质拾遗",
            clips = metas,
            reasons = reasons,
            isDemo = isDemo,
            suggestedStyle = NarrativeStyle.DIARY,
            suggestedBgm = BgmTrack.CITY_CHILL,
            suggestedLut = ColorLutPreset.FILM_DAILY,
            suggestedTransition = ClipTransition.CROSS_DISSOLVE,
            suggestedTargetDurationSec = 20,
            openingTitleDefault = TimeCapsuleNaming.defaultOpeningTitle(CapsuleKind.HIGHLIGHT_REEL, title, isDemo),
            openingSubtitleDefault = TimeCapsuleNaming.defaultOpeningSubtitle(
                CapsuleKind.HIGHLIGHT_REEL, dateRange, metas.size, total
            ),
            engineLabel = ENGINE_LABEL
        )
    }

    // ---------------------------------------------------------------------
    // 选择、风格与元数据辅助
    // ---------------------------------------------------------------------

    /**
     * 预处理素材池：
     * - 忽略缺少拍摄时间或 id 的脏数据；
     * - 同一原片文件且同一拍摄时间的片段只保留一份（时间胶囊草稿会复制片段并保留原始 filePath + capturedAt，
     *   若不去重，反复生成/导出草稿会让同一段回忆被重复计数）；同一键下优先保留非时间胶囊工程的源片段。
     */
    private fun prepareValidClips(allClips: List<ClipEntity>): List<ClipEntity> {
        val valid = allClips.filter { it.capturedAt > 0L && it.id > 0L }
        if (valid.isEmpty()) return emptyList()
        val byKey = linkedMapOf<String, ClipEntity>()
        valid.sortedWith(compareBy<ClipEntity> { it.id }.thenBy { it.projectId }).forEach { clip ->
            val key = if (clip.filePath.isNotBlank()) {
                "file:${clip.filePath}|${clip.capturedAt}"
            } else {
                "id:${clip.id}"
            }
            val existing = byKey[key]
            if (existing == null) {
                byKey[key] = clip
            } else {
                val existingIsCapsuleCopy = existing.selectionReason.startsWith(TimeCapsuleNaming.SELECTION_REASON_PREFIX)
                val incomingIsCapsuleCopy = clip.selectionReason.startsWith(TimeCapsuleNaming.SELECTION_REASON_PREFIX)
                if (existingIsCapsuleCopy && !incomingIsCapsuleCopy) {
                    byKey[key] = clip
                }
            }
        }
        return byKey.values.sortedWith(compareBy<ClipEntity> { it.capturedAt }.thenBy { it.id })
    }

    private fun rankScore(clip: ClipEntity): Int {
        var score = qualityScore(clip)
        if (clip.voiceNote.isNotBlank()) score += VOICE_RANK_BONUS
        if (isHighQuality(clip)) score += HIGH_QUALITY_RANK_BONUS
        return score
    }

    /**
     * 优选可用片段：排除低画质片段，若合格片段数量不足 [minCountForFallback] 则退回全部素材。
     */
    private fun preferAcceptable(clips: List<ClipEntity>, minCountForFallback: Int): List<ClipEntity> {
        val distinct = clips.distinctBy { it.id }
        if (distinct.size <= minCountForFallback) return distinct
        val acceptable = distinct.filter { !isLowQuality(it) }
        return if (acceptable.size >= minCountForFallback) acceptable else distinct
    }

    /**
     * 按综合分（画质 + 口述 + 高画质）从高到低取前 [maxCount] 段，再按原始拍摄时间升序返回；
     * 同一输入必得同一顺序（同分按拍摄时间倒序、片段 id 倒序）。
     */
    private fun selectTopChronological(
        clips: List<ClipEntity>,
        maxCount: Int,
        minCountForFallback: Int
    ): List<ClipEntity> {
        val pool = preferAcceptable(clips, minCountForFallback)
        return pool.sortedWith(
            compareByDescending<ClipEntity> { rankScore(it) }
                .thenByDescending { it.capturedAt }
                .thenByDescending { it.id }
        )
            .take(maxCount.coerceAtLeast(1))
            .sortedWith(compareBy<ClipEntity> { it.capturedAt }.thenBy { it.id })
    }

    private fun buildClipMeta(
        clip: ClipEntity,
        orderIndex: Int,
        roleLabel: String,
        reason: String,
        demoProjectIds: Set<Long>,
        zone: ZoneId
    ): CapsuleClip {
        val excerpt = TimeCapsuleNaming.cleanVoiceExcerpt(clip.voiceNote)
        return CapsuleClip(
            clipId = clip.id,
            orderIndex = orderIndex,
            capturedAtMs = clip.capturedAt,
            durationMs = clip.durationMs.coerceAtLeast(0L),
            roleLabel = roleLabel,
            reason = reason,
            qualityScore = qualityScore(clip),
            isHighQuality = isHighQuality(clip),
            hasVoiceNote = clip.voiceNote.isNotBlank(),
            voiceExcerpt = excerpt,
            isDemo = isDemoClip(clip, demoProjectIds)
        )
    }

    private fun qualitySuffix(clip: ClipEntity): String = buildString {
        if (clip.voiceNote.isNotBlank()) append(" · 含口述线索")
        if (isHighQuality(clip)) append(" · 高画质")
        append(" · 画质分 ${qualityScore(clip)}")
    }

    private fun themeProfile(
        clusterId: String,
        hintText: String
    ): Triple<NarrativeStyle, BgmTrack, ColorLutPreset> {
        val id = clusterId.lowercase(Locale.ROOT)
        val text = hintText.lowercase(Locale.ROOT)
        return when {
            id.contains("food") || text.contains("美食") || text.contains("探店") || text.contains("咖啡") || text.contains("吃") ->
                Triple(NarrativeStyle.GUIDE, BgmTrack.CAFE_LOFI, ColorLutPreset.CAFE_WARM)
            id.contains("night") || text.contains("夜") || text.contains("霓虹") ->
                Triple(NarrativeStyle.DIARY, BgmTrack.CITY_CHILL, ColorLutPreset.CYBER_NIGHT)
            id.contains("people") || text.contains("人物") || text.contains("口述") || text.contains("互动") ->
                Triple(NarrativeStyle.HUMOR, BgmTrack.CAMPUS_UPBEAT, ColorLutPreset.ORIGINAL)
            id.contains("travel") || text.contains("漫游") || text.contains("风景") || text.contains("户外") ->
                Triple(NarrativeStyle.DIARY, BgmTrack.CITY_CHILL, ColorLutPreset.FILM_DAILY)
            else -> Triple(NarrativeStyle.DIARY, BgmTrack.CITY_CHILL, ColorLutPreset.FILM_DAILY)
        }
    }

    private fun stableKeyPart(raw: String): String = Integer.toHexString(raw.hashCode())
}
