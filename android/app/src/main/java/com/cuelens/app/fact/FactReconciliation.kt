package com.cuelens.app.fact

import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.KeyValueStore
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.FactCheckDraft
import org.json.JSONObject

/**
 * 任务卡 01 · 事实更新的证据归一化工具（纯 Kotlin）。
 *
 * 事实是否属于「同一证据」由五要素共同决定：来源片段、来源类型、类别、归一化值、关联冲突证据。
 * - [token] 给出类别相关的归一化值：
 *   * 价格：金额集合 + 去掉金额/货币/通用量词后的商品名残词（「美式18元」≠「拿铁18元」，但「¥18」「18 元」「18元/杯」同为 18）；
 *   * 店名/地点：复用 [FactConflictEngine.normalizeName]；
 *   * 时间：时段/时刻集合；其他：去标点小写文本。
 * - 关联冲突证据由 [FactReconciliationEngine] 通过比较音频/画面冲突字段（口述原文、画面原文、画面来源片段）是否相同判断。
 */
internal object FactValueTokens {

    private val NUMBER_REGEX = Regex("""\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?""")
    private val TIME_RANGE_REGEX = Regex("""(\d{1,2})\s*[:：]\s*(\d{2})\s*[-~～—–至到]\s*(\d{1,2})\s*[:：]\s*(\d{2})""")
    private val CLOCK_REGEX = Regex("""(\d{1,2})\s*[:：]\s*(\d{2})""")

    /** 价格文本中的通用词 / 量词（长词在前）。剥离后剩余部分视为商品名。 */
    private val PRICE_GENERIC_WORDS = listOf(
        "人民币", "rmb", "cny", "每杯", "每份", "人均", "每人", "大约", "大概", "售价", "价格", "单价",
        "只要", "仅需", "只需", "左右", "上下", "免费", "毫升", "kg", "ml", "元", "块", "圆", "起", "约",
        "仅", "才", "杯", "份", "人", "个", "碗", "瓶", "位", "斤", "两", "克", "g"
    )

    fun token(category: FactCategory, raw: String): String {
        val normalized = FactConflictEngine.toHalfWidth(raw).trim()
        if (normalized.isEmpty()) return "empty"
        return when (category) {
            FactCategory.PRICE -> priceToken(normalized)
            FactCategory.PLACE -> "name:" + FactConflictEngine.normalizeName(normalized).ifBlank { FactConflictEngine.canonicalText(normalized) }
            FactCategory.TIME -> timeToken(normalized)
            FactCategory.OTHER -> "other:" + FactConflictEngine.canonicalText(normalized).ifBlank { "empty" }
        }
    }

    private fun priceToken(normalized: String): String {
        val amounts = FactConflictEngine.normalizePriceValues(normalized).sorted()
        val amountToken = amounts.joinToString("|") { FactConflictEngine.formatPrice(it) }
        var residual = normalized.lowercase().replace(NUMBER_REGEX, " ")
        PRICE_GENERIC_WORDS.forEach { residual = residual.replace(it, " ") }
        residual = FactConflictEngine.canonicalText(residual)
        return when {
            residual.isEmpty() && amountToken.isEmpty() -> "text:" + FactConflictEngine.canonicalText(normalized)
            residual.isEmpty() -> amountToken
            amountToken.isEmpty() -> "text:$residual"
            else -> "$residual#$amountToken"
        }
    }

    private fun timeToken(normalized: String): String {
        val ranges = TIME_RANGE_REGEX.findAll(normalized).mapNotNull { m ->
            val s = clock(m.groupValues[1], m.groupValues[2]) ?: return@mapNotNull null
            val e = clock(m.groupValues[3], m.groupValues[4]) ?: return@mapNotNull null
            "$s-$e"
        }.sorted().toList()
        val clocks = CLOCK_REGEX.findAll(normalized).mapNotNull { m ->
            clock(m.groupValues[1], m.groupValues[2])
        }.sorted().toList()
        return if (ranges.isEmpty() && clocks.isEmpty()) {
            "text:" + FactConflictEngine.canonicalText(normalized).ifBlank { "empty" }
        } else {
            "time:r${ranges.joinToString(",")};c${clocks.joinToString(",")}"
        }
    }

    private fun clock(hour: String, minute: String): String? {
        val h = hour.toIntOrNull() ?: return null
        val m = minute.toIntOrNull() ?: return null
        if (h !in 0..24 || m !in 0..59) return null
        return "$h:${m.toString().padStart(2, '0')}"
    }
}

/**
 * 人工修正守卫：用户通过「修正」对话框改写了某条事实文本时记录其原始来源与原文，
 * 供后续自动抽取识别「这条草稿已被人工改写替换」，避免旧的错误草稿重新冒出来。
 */
internal data class ManualFactGuard(
    val factId: Long,
    val projectId: Long,
    val sourceClipId: Long?,
    val originalSourceType: String,
    val category: FactCategory,
    val originalValue: String,
    val originalToken: String
) {
    companion object {
        fun fromExisting(existing: FactCheckEntity): ManualFactGuard? {
            if (existing.id <= 0L) return null
            val category = FactCategory.fromNameSafe(existing.category)
            return ManualFactGuard(
                factId = existing.id,
                projectId = existing.projectId,
                sourceClipId = existing.sourceClipId,
                originalSourceType = existing.sourceType,
                category = category,
                originalValue = existing.valueText,
                originalToken = FactValueTokens.token(category, existing.valueText)
            )
        }
    }
}

/** 人工修正守卫的持久化（`cuelens_settings` 的 `edit_protect_fact_guards_v1` 键，按 `projectId:factId` 存放）。 */
internal class FactManualGuardStore(
    private val store: KeyValueStore
) {
    fun list(projectId: Long): List<ManualFactGuard> {
        val root = readRoot()
        val keys = root.keys()
        val out = mutableListOf<ManualFactGuard>()
        while (keys.hasNext()) {
            val obj = root.optJSONObject(keys.next()) ?: continue
            if (obj.optLong("projectId", -1L) != projectId) continue
            decode(obj)?.let { out += it }
        }
        return out.sortedBy { it.factId }
    }

    fun save(guard: ManualFactGuard) {
        val root = readRoot()
        root.put(
            key(guard.projectId, guard.factId),
            JSONObject()
                .put("factId", guard.factId)
                .put("projectId", guard.projectId)
                .put("sourceClipId", guard.sourceClipId ?: JSONObject.NULL)
                .put("originalSourceType", guard.originalSourceType)
                .put("category", guard.category.name)
                .put("originalValue", guard.originalValue)
                .put("originalToken", guard.originalToken)
        )
        persist(root)
    }

    fun find(projectId: Long, factId: Long): ManualFactGuard? {
        val obj = readRoot().optJSONObject(key(projectId, factId)) ?: return null
        return decode(obj)
    }

    fun removeIds(projectId: Long, factIds: Collection<Long>) {
        if (factIds.isEmpty()) return
        val root = readRoot()
        var changed = false
        factIds.forEach { id ->
            val k = key(projectId, id)
            if (root.has(k)) {
                root.remove(k)
                changed = true
            }
        }
        if (changed) persist(root)
    }

    fun clearProject(projectId: Long) {
        val root = readRoot()
        val keys = root.keys().asSequence().filter { k ->
            root.optJSONObject(k)?.optLong("projectId", -1L) == projectId
        }.toList()
        if (keys.isEmpty()) return
        keys.forEach { root.remove(it) }
        persist(root)
    }

    private fun decode(obj: JSONObject): ManualFactGuard? {
        val factId = obj.optLong("factId", -1L)
        val projectId = obj.optLong("projectId", -1L)
        if (factId <= 0L || projectId <= 0L) return null
        val clipId = if (obj.isNull("sourceClipId")) null else obj.optLong("sourceClipId", 0L).takeIf { it > 0L }
        return ManualFactGuard(
            factId = factId,
            projectId = projectId,
            sourceClipId = clipId,
            originalSourceType = obj.optString("originalSourceType", FactSourceTypes.VOICE),
            category = FactCategory.fromNameSafe(obj.optString("category", "")),
            originalValue = obj.optString("originalValue", ""),
            originalToken = obj.optString("originalToken", "")
        )
    }

    private fun readRoot(): JSONObject {
        val raw = store.getString(KEY)
        if (raw.isNullOrBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun persist(root: JSONObject) {
        if (root.length() == 0) store.remove(KEY) else store.putString(KEY, root.toString())
    }

    private fun key(projectId: Long, factId: Long): String = "$projectId:$factId"

    companion object {
        const val KEY = "edit_protect_fact_guards_v1"
    }
}

internal data class FactReconcileOutcome(
    val rows: List<FactCheckEntity>,
    val preservedVerified: Int = 0,
    val preservedAdjudicated: Int = 0,
    val resetToPending: Int = 0,
    val manualKept: Int = 0,
    val removedAutoRows: Int = 0,
    val guardsToDrop: List<Long> = emptyList()
)

/**
 * 任务卡 01 · 事实更新协调引擎（纯 Kotlin，可 JVM 单测）。
 *
 * 取代旧实现「清空整表后按 verified=false 重建」的做法：
 * 1. 自动事实与已有行按「来源片段 + 来源类型 + 类别 + 归一化值」匹配为同一证据：
 *    - 完全相同证据 → 保留原行 id、人工确认（verified）与冲突裁决（采用口述 / 采用画面 / 无法判断）；
 *    - 变价（18→28）或换来源（片段 A→B）→ 视为新证据，新建/重置为待核对；
 *    - 新增画面冲突或冲突证据变化 → 重新进入 PENDING（verified=false），不再沿用旧确认；
 * 2. 人工修正行（sourceType=MANUAL）始终保留手改文本与 id，并利用 [ManualFactGuard] 压制被它替换掉的旧草稿；
 * 3. 同价不同商品通过商品名残词区分（「美式18元」与「拿铁18元」是两条证据）；
 * 4. 删除来源片段（clipIds 中不存在）的自动事实被清理，人工修正行与其它片段事实保留；
 * 5. 画面 OCR 事实缺省时沿用库中仍有效片段上的既有 OCR 事实（保持既有行为）。
 */
internal object FactReconciliationEngine {

    private const val FAMILY_VOICE = "VOICE"
    private const val FAMILY_VISUAL = "VISUAL_OCR"
    private const val FAMILY_MANUAL = "MANUAL"

    private fun familyOf(sourceType: String): String = when (sourceType) {
        FactSourceTypes.VISUAL_OCR -> FAMILY_VISUAL
        FactSourceTypes.MANUAL -> FAMILY_MANUAL
        else -> FAMILY_VOICE
    }

    private fun evidenceValue(row: FactCheckEntity): String =
        if (familyOf(row.sourceType) != FAMILY_VISUAL && row.conflictVoiceValue.isNotBlank()) {
            row.conflictVoiceValue
        } else {
            row.valueText
        }

    private fun evidenceKey(sourceClipId: Long?, family: String, category: FactCategory, rawValue: String): String =
        "${sourceClipId ?: "-"}|$family|${category.name}|${FactValueTokens.token(category, rawValue)}"

    private data class Adjudicated(val state: FactConflictState, val valueText: String, val verified: Boolean)

    fun reconcile(
        projectId: Long,
        existing: List<FactCheckEntity>,
        drafts: List<FactCheckDraft>,
        clipIds: Set<Long>,
        manualGuards: Collection<ManualFactGuard> = emptyList(),
        isDemoProject: Boolean = false,
        carryVisualWhenMissing: Boolean = true,
        /**
         * 为 null 时 drafts 代表整个项目的自动事实快照（未出现的自动事实会被清理）；
         * 非 null 时只重新判定属于这些片段（以及 drafts 中显式引用的片段）的事实，其它片段的既有事实原样保留。
         */
        scopeClipIds: Set<Long>? = null
    ): FactReconcileOutcome {
        val projectExisting = existing.filter { it.projectId == projectId }
        val manualRows = projectExisting.filter { familyOf(it.sourceType) == FAMILY_MANUAL }
        val autoVoiceRows = projectExisting.filter { familyOf(it.sourceType) == FAMILY_VOICE }
        val autoVisualRows = projectExisting.filter { familyOf(it.sourceType) == FAMILY_VISUAL }
        val guardByFactId = manualGuards.filter { it.projectId == projectId }.associateBy { it.factId }

        // 只有仍属于本项目的片段才允许贡献事实；人工录入行不受片段删除影响。
        fun clipAlive(id: Long?): Boolean = id == null || id in clipIds

        fun suppressedByManual(
            clipId: Long?,
            category: FactCategory,
            rawValue: String,
            originalSourceType: String
        ): Boolean {
            val token = FactValueTokens.token(category, rawValue)
            for (manual in manualRows) {
                if (manual.sourceClipId != clipId) continue
                if (FactCategory.fromNameSafe(manual.category) != category) continue
                // 与人工修正行当前生效值同证据：不重复生成
                if (FactValueTokens.token(category, evidenceValue(manual)) == token) return true
                // 与人工修正行替换掉的旧草稿同来源同值：视为已被人工替换
                val guard = guardByFactId[manual.id] ?: continue
                if (guard.sourceClipId == clipId &&
                    guard.category == category &&
                    guard.originalSourceType == originalSourceType &&
                    guard.originalToken == token
                ) {
                    return true
                }
            }
            return false
        }

        val incomingVoiceRaw = drafts.filter {
            familyOf(it.sourceType) == FAMILY_VOICE && clipAlive(it.sourceClipId)
        }.filterNot {
            suppressedByManual(it.sourceClipId, it.category, it.extractedValue, FactSourceTypes.VOICE)
        }.filter { it.extractedValue.isNotBlank() }
        val incomingVoice = incomingVoiceRaw.distinctBy {
            evidenceKey(it.sourceClipId, FAMILY_VOICE, it.category, it.extractedValue)
        }

        val incomingVisualRaw = drafts.filter {
            familyOf(it.sourceType) == FAMILY_VISUAL && clipAlive(it.sourceClipId)
        }.filterNot {
            suppressedByManual(it.sourceClipId, it.category, it.extractedValue, FactSourceTypes.VISUAL_OCR)
        }.filter { it.extractedValue.isNotBlank() }
        val incomingVisual = incomingVisualRaw.distinctBy {
            evidenceKey(it.sourceClipId, FAMILY_VISUAL, it.category, it.extractedValue)
        }

        // 画面 OCR 缺省时沿用既有有效画面事实；按片段范围更新时保留其它片段的画面事实。
        val carriedVisuals = mutableListOf<FactCheckDraft>()
        val incomingVisualKeys = incomingVisual.map {
            evidenceKey(it.sourceClipId, FAMILY_VISUAL, it.category, it.extractedValue)
        }.toSet()
        if (incomingVisual.isEmpty() && carryVisualWhenMissing) {
            autoVisualRows.filter { clipAlive(it.sourceClipId) }.forEach { row ->
                val category = FactCategory.fromNameSafe(row.category)
                val key = evidenceKey(row.sourceClipId, FAMILY_VISUAL, category, row.valueText)
                if (key !in incomingVisualKeys) {
                    carriedVisuals += FactCheckDraft(category, row.label, row.valueText, row.sourceClipId, FactSourceTypes.VISUAL_OCR)
                }
            }
        } else if (scopeClipIds != null) {
            autoVisualRows.filter { row ->
                row.sourceClipId != null && row.sourceClipId in clipIds && row.sourceClipId !in scopeClipIds
            }.forEach { row ->
                val category = FactCategory.fromNameSafe(row.category)
                val key = evidenceKey(row.sourceClipId, FAMILY_VISUAL, category, row.valueText)
                if (key !in incomingVisualKeys) {
                    carriedVisuals += FactCheckDraft(category, row.label, row.valueText, row.sourceClipId, FactSourceTypes.VISUAL_OCR)
                }
            }
        }
        val finalVisualDrafts = (incomingVisual + carriedVisuals).distinctBy {
            evidenceKey(it.sourceClipId, FAMILY_VISUAL, it.category, it.extractedValue)
        }

        // 组织口述侧输入：人工修正行 + 本次自动草稿 +（按范围更新时）范围外仍有效的既有自动行。
        val voiceInputs = mutableListOf<FactInput>()
        manualRows.forEach { manual ->
            voiceInputs += FactInput(
                category = FactCategory.fromNameSafe(manual.category),
                value = evidenceValue(manual).trim(),
                sourceType = FactSourceTypes.MANUAL,
                sourceClipId = manual.sourceClipId,
                label = manual.label
            )
        }
        incomingVoice.forEach { draft ->
            voiceInputs += FactInput(
                category = draft.category,
                value = draft.extractedValue.trim(),
                sourceType = FactSourceTypes.VOICE,
                sourceClipId = draft.sourceClipId,
                label = draft.label
            )
        }
        val incomingVoiceKeys = incomingVoice.map {
            evidenceKey(it.sourceClipId, FAMILY_VOICE, it.category, it.extractedValue)
        }.toSet()
        if (scopeClipIds != null) {
            autoVoiceRows.filter { row ->
                val alive = clipAlive(row.sourceClipId)
                val inScope = row.sourceClipId != null && row.sourceClipId in scopeClipIds
                alive && !inScope
            }.forEach { row ->
                val category = FactCategory.fromNameSafe(row.category)
                val value = evidenceValue(row)
                val key = evidenceKey(row.sourceClipId, FAMILY_VOICE, category, value)
                if (key !in incomingVoiceKeys) {
                    voiceInputs += FactInput(
                        category = category,
                        value = value.trim(),
                        sourceType = row.sourceType,
                        sourceClipId = row.sourceClipId,
                        label = row.label
                    )
                }
            }
        }

        val visualInputs = finalVisualDrafts.map {
            FactInput(
                category = it.category,
                value = it.extractedValue.trim(),
                sourceType = FactSourceTypes.VISUAL_OCR,
                sourceClipId = it.sourceClipId,
                label = it.label
            )
        }

        val builtRows = FactConflictEngine.buildRows(voiceInputs, visualInputs)

        val manualByKey = manualRows.groupBy {
            evidenceKey(it.sourceClipId, FAMILY_MANUAL, FactCategory.fromNameSafe(it.category), evidenceValue(it))
        }
        val autoVoiceByKey = autoVoiceRows.groupBy {
            evidenceKey(it.sourceClipId, FAMILY_VOICE, FactCategory.fromNameSafe(it.category), evidenceValue(it))
        }
        val autoVisualByKey = autoVisualRows.groupBy {
            evidenceKey(it.sourceClipId, FAMILY_VISUAL, FactCategory.fromNameSafe(it.category), it.valueText)
        }

        val usedExistingIds = mutableSetOf<Long>()
        var preservedVerified = 0
        var preservedAdjudicated = 0
        var resetToPending = 0
        val output = mutableListOf<FactCheckEntity>()

        builtRows.forEach { built ->
            val family = familyOf(built.sourceType)
            val builtVoiceValue = built.conflictVoiceValue.trim()
            val evidenceRaw = if (family == FAMILY_VISUAL) built.valueText else builtVoiceValue.ifBlank { built.valueText }
            val key = evidenceKey(built.sourceClipId, family, built.category, evidenceRaw)
            val pool = when (family) {
                FAMILY_MANUAL -> manualByKey[key].orEmpty()
                FAMILY_VISUAL -> autoVisualByKey[key].orEmpty()
                else -> autoVoiceByKey[key].orEmpty()
            }
            val match = pool.firstOrNull { it.id !in usedExistingIds }
            if (match != null) usedExistingIds += match.id
            val row = mergeRow(
                projectId = projectId,
                existing = match,
                built = built,
                isDemoProject = isDemoProject
            )
            if (match != null) {
                val state = FactConflictState.fromNameSafe(row.conflictState)
                if (row.verified) preservedVerified += 1
                if (state.isAdjudicated) preservedAdjudicated += 1
                if (state == FactConflictState.PENDING && !FactConflictState.fromNameSafe(match.conflictState).isConflict) {
                    resetToPending += 1
                }
            }
            output += row
        }

        // 防御性兜底：人工修正行无论规则层如何分组都必须保留。
        manualRows.forEach { manual ->
            if (output.none { it.id == manual.id && it.id > 0L }) {
                output += manual.copy(projectId = projectId)
            }
        }

        val keptIds = output.map { it.id }.filter { it > 0L }.toSet()
        val guardsToDrop = manualGuards.filter { it.projectId == projectId && it.factId !in keptIds }.map { it.factId }
        val manualKept = output.count { familyOf(it.sourceType) == FAMILY_MANUAL }
        val removedAuto = projectExisting.count { row ->
            familyOf(row.sourceType) != FAMILY_MANUAL && (row.id <= 0L || row.id !in keptIds)
        }
        return FactReconcileOutcome(
            rows = output,
            preservedVerified = preservedVerified,
            preservedAdjudicated = preservedAdjudicated,
            resetToPending = resetToPending,
            manualKept = manualKept,
            removedAutoRows = removedAuto,
            guardsToDrop = guardsToDrop
        )
    }

    private fun mergeRow(
        projectId: Long,
        existing: FactCheckEntity?,
        built: AnnotatedFact,
        isDemoProject: Boolean
    ): FactCheckEntity {
        val builtState = built.conflictState
        val family = familyOf(built.sourceType)
        val isManual = family == FAMILY_MANUAL
        val outSourceType = when (family) {
            FAMILY_MANUAL -> FactSourceTypes.MANUAL
            else -> built.sourceType
        }
        val label = when {
            isManual && existing != null && existing.label.isNotBlank() -> existing.label
            isDemoProject && existing?.label?.startsWith("演示数据") == true -> existing.label
            isDemoProject && !built.label.startsWith("演示数据") -> "演示数据 · ${built.label}"
            else -> built.label
        }
        fun entity(
            id: Long,
            state: FactConflictState,
            valueText: String,
            verified: Boolean
        ): FactCheckEntity = FactCheckEntity(
            id = id,
            projectId = projectId,
            category = built.category.name,
            label = label,
            valueText = valueText,
            verified = verified,
            sourceClipId = built.sourceClipId,
            sourceType = outSourceType,
            conflictState = state.name,
            conflictVoiceValue = built.conflictVoiceValue,
            conflictVisualValue = built.conflictVisualValue,
            conflictVisualClipId = built.conflictVisualClipId,
            conflictReason = built.conflictReason
        )

        if (existing == null) {
            // 新证据一律待核对；口述 vs 画面矛盾进入待裁决冲突。
            return entity(
                id = 0L,
                state = builtState,
                valueText = built.valueText,
                verified = false
            )
        }

        val existingState = FactConflictState.fromNameSafe(existing.conflictState)
        val sameVisualEvidence = existing.conflictVisualValue.trim() == built.conflictVisualValue.trim() &&
            existing.conflictVisualClipId == built.conflictVisualClipId
        val sameConflictEvidence = sameVisualEvidence &&
            existing.conflictVoiceValue.trim() == built.conflictVoiceValue.trim()

        // 1) 规则判定为口述 vs 画面冲突：只接受与既有裁决完全相同的冲突证据，否则重新待裁决。
        if (builtState == FactConflictState.PENDING) {
            if (existingState.isAdjudicated && sameConflictEvidence) {
                val decided = reapplyAdjudication(existingState, built, existing.valueText)
                return entity(existing.id, decided.state, decided.valueText, decided.verified)
            }
            return entity(
                id = existing.id,
                state = FactConflictState.PENDING,
                valueText = built.conflictVoiceValue.ifBlank { built.valueText },
                verified = false
            )
        }

        // 2) 规则判定为无冲突（一致 / 需人工比对 / 无画面依据）。
        if (existingState.isAdjudicated) {
            if (sameConflictEvidence && builtState != FactConflictState.NONE) {
                // 冲突双方证据未变，仅规则结论被归为一致/需人工比对：保留用户裁决结果。
                val decided = reapplyAdjudication(existingState, built, existing.valueText)
                return entity(existing.id, decided.state, decided.valueText, decided.verified)
            }
            // 画面证据变化或消失：原裁决依据已失效，重新待核对。
            val value = if (isManual) existing.valueText else built.valueText
            return entity(existing.id, builtState, value, false)
        }
        if (existingState == FactConflictState.PENDING) {
            // 原待裁决冲突因新证据消失/变化而解除：不继承确认，回到规则状态待核对。
            val value = if (isManual) existing.valueText else built.valueText
            return entity(existing.id, builtState, value, false)
        }

        // 3) 普通行（无冲突或一致/需人工比对）：同一证据保留原确认结果、原展示文本与人工手改文本。
        val value = when {
            isManual -> existing.valueText
            // 归一化后同一证据（如「18元」与「¥18.00」）：保留用户已确认过的原文本，不因格式变化反复抖动。
            FactValueTokens.token(built.category, existing.valueText) ==
                FactValueTokens.token(built.category, built.valueText) -> existing.valueText
            else -> built.valueText
        }
        return entity(existing.id, builtState, value, existing.verified)
    }

    private fun reapplyAdjudication(
        state: FactConflictState,
        built: AnnotatedFact,
        fallbackValue: String
    ): Adjudicated = when (state) {
        FactConflictState.ADOPTED_VOICE -> Adjudicated(
            FactConflictState.ADOPTED_VOICE,
            built.conflictVoiceValue.ifBlank { built.valueText },
            true
        )
        FactConflictState.ADOPTED_VISUAL -> Adjudicated(
            FactConflictState.ADOPTED_VISUAL,
            FactConflictEngine.primaryVisualValue(built.conflictVisualValue).ifBlank { fallbackValue },
            true
        )
        FactConflictState.UNDETERMINED -> Adjudicated(
            FactConflictState.UNDETERMINED,
            built.conflictVoiceValue.ifBlank { built.valueText },
            false
        )
        else -> Adjudicated(state, fallbackValue, false)
    }
}
