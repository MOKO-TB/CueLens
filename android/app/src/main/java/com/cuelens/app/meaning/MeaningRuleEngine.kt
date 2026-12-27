package com.cuelens.app.meaning

/**
 * 任务卡 08 · 可解释规则比较器（纯 Kotlin，可 JVM 单测）。
 *
 * 比较「参考原句」与「当前成片句」（均已清洗）：
 * 1. 词法单元做最长公共子序列匹配，未匹配单元即变化处；否定 / 转折 / 范围 / 数值单位的增删改按规则归类；
 * 2. 价格（元 / 块 / 毛 / 角 / 折）的数值变化不生成提示，只计数并交给既有「事实核对」，避免重复弹窗；
 * 3. 同义替换、错别字修正、口癖 / 程度词 / 主观标记的删减在归一阶段已被吸收，不会误报为改意；
 * 4. 输出中文可解释说明与变化词高亮（字符下标对应清洗后的展示文本）。
 */
internal data class MeaningRuleOutcome(
    val kinds: List<MeaningIssueKind>,
    val explanations: List<String>,
    val highlightsOriginal: List<MeaningHighlight>,
    val highlightsEdited: List<MeaningHighlight>,
    val priceDelegatedCount: Int,
    val contentDiffChars: Int,
    val risk: MeaningRisk
) {
    val hasFinding: Boolean get() = kinds.isNotEmpty()
}

internal object MeaningRuleEngine {

    private val KIND_ORDER: List<MeaningIssueKind> = listOf(
        MeaningIssueKind.NEGATION_DROPPED,
        MeaningIssueKind.NEGATION_ADDED,
        MeaningIssueKind.CONTRAST_CUT,
        MeaningIssueKind.CONTRAST_DROPPED,
        MeaningIssueKind.CONTRAST_ADDED,
        MeaningIssueKind.SCOPE_EXPANDED,
        MeaningIssueKind.SCOPE_NARROWED,
        MeaningIssueKind.SCOPE_RESTRICT_DROPPED,
        MeaningIssueKind.OBSERVATION_TO_EXISTENCE,
        MeaningIssueKind.NUMBER_CHANGED,
        MeaningIssueKind.UNIT_CHANGED,
        MeaningIssueKind.TEXT_CHANGED
    )

    private const val MAX_CONTENT_X = 10

    fun compare(originalRaw: String, editedRaw: String): MeaningRuleOutcome {
        val original = MeaningTextAnalyzer.analyze(originalRaw)
        val edited = MeaningTextAnalyzer.analyze(editedRaw)
        return compareAnalyses(original, edited)
    }

    fun compareAnalyses(original: MeaningTextAnalysis, edited: MeaningTextAnalysis): MeaningRuleOutcome {
        val a = original.units
        val b = edited.units
        val (matchedA, matchedB) = lcsMatched(a, b)
        val deleted = a.indices.filter { !matchedA[it] }
        val inserted = b.indices.filter { !matchedB[it] }

        val kinds = LinkedHashSet<MeaningIssueKind>()
        val explanations = LinkedHashMap<MeaningIssueKind, String>()
        val highlights = mutableListOf<MeaningHighlight>()

        fun addKind(kind: MeaningIssueKind, explanation: String) {
            kinds += kind
            if (!explanations.containsKey(kind)) explanations[kind] = explanation
        }

        val origNeg = a.filter { it.kind == MeaningUnitKind.NEGATION }
        val editNeg = b.filter { it.kind == MeaningUnitKind.NEGATION }
        val origContrast = a.filter { it.kind == MeaningUnitKind.CONTRAST || it.kind == MeaningUnitKind.CONCESSION }
        val editContrast = b.filter { it.kind == MeaningUnitKind.CONTRAST || it.kind == MeaningUnitKind.CONCESSION }
        val origAll = a.filter { it.kind == MeaningUnitKind.SCOPE_UNIVERSAL }
        val editAll = b.filter { it.kind == MeaningUnitKind.SCOPE_UNIVERSAL }
        val origRestrict = a.filter { it.kind == MeaningUnitKind.SCOPE_RESTRICT }
        val editRestrict = b.filter { it.kind == MeaningUnitKind.SCOPE_RESTRICT }

        // ---------------- 数值与单位（价格交给事实核对） ----------------
        val delQuantityIdx = deleted.filter { a[it].kind == MeaningUnitKind.QUANTITY }
        val insQuantityIdx = inserted.filter { b[it].kind == MeaningUnitKind.QUANTITY }
        val quantityHighlights = mutableMapOf<Pair<MeaningSide, Int>, Pair<String, Boolean>>()
        var priceDelegated = 0

        val pairCount = minOf(delQuantityIdx.size, insQuantityIdx.size)
        for (k in 0 until pairCount) {
            val qi = a[delQuantityIdx[k]]
            val qj = b[insQuantityIdx[k]]
            val x = qi.quantity!!
            val y = qj.quantity!!
            if (x.isPrice && y.isPrice) {
                priceDelegated += 1
                quantityHighlights[MeaningSide.ORIGINAL to delQuantityIdx[k]] = "价格「${qi.surface}」（交事实核对）" to false
                quantityHighlights[MeaningSide.EDITED to insQuantityIdx[k]] = "价格「${qj.surface}」（交事实核对）" to false
                continue
            }
            val sameAmount = x.dimension == y.dimension && x.keyAmount == y.keyAmount
            if (sameAmount) continue // 语义等价（如 30 分钟 = 半小时、3 块 = 3 元）
            if (x.dimension == y.dimension && x.numeral == y.numeral && x.canonicalUnit != y.canonicalUnit) {
                addKind(
                    MeaningIssueKind.UNIT_CHANGED,
                    "原句「${qi.surface}」→成片「${qj.surface}」：数字相同但单位变了，实际数值从 ${MeaningTextAnalyzer.formatNumber(x.canonicalAmount)} ${x.canonicalUnit} 变为 ${MeaningTextAnalyzer.formatNumber(y.canonicalAmount)} ${y.canonicalUnit}，请复核。"
                )
            } else {
                addKind(
                    MeaningIssueKind.NUMBER_CHANGED,
                    "原句「${qi.surface}」→成片「${qj.surface}」：数值 / 单位变了（原 ${MeaningTextAnalyzer.formatNumber(x.canonicalAmount)} ${x.canonicalUnit}，成片 ${MeaningTextAnalyzer.formatNumber(y.canonicalAmount)} ${y.canonicalUnit}），请复核。"
                )
            }
            quantityHighlights[MeaningSide.ORIGINAL to delQuantityIdx[k]] = "原句数值 / 单位「${qi.surface}」" to true
            quantityHighlights[MeaningSide.EDITED to insQuantityIdx[k]] = "成片数值 / 单位「${qj.surface}」" to true
        }
        for (idx in pairCount until delQuantityIdx.size) {
            val u = a[delQuantityIdx[idx]]
            val q = u.quantity!!
            if (q.isPrice) {
                priceDelegated += 1
                quantityHighlights[MeaningSide.ORIGINAL to delQuantityIdx[idx]] = "价格「${u.surface}」（交事实核对）" to false
            } else {
                addKind(
                    MeaningIssueKind.NUMBER_CHANGED,
                    "原句里的数值 / 单位「${u.surface}」在成片句中不见了，请确认是否有意删去。"
                )
                quantityHighlights[MeaningSide.ORIGINAL to delQuantityIdx[idx]] = "被删去的数值 / 单位「${u.surface}」" to true
            }
        }
        for (idx in pairCount until insQuantityIdx.size) {
            val u = b[insQuantityIdx[idx]]
            val q = u.quantity!!
            if (q.isPrice) {
                priceDelegated += 1
                quantityHighlights[MeaningSide.EDITED to insQuantityIdx[idx]] = "价格「${u.surface}」（交事实核对）" to false
            } else {
                addKind(
                    MeaningIssueKind.NUMBER_CHANGED,
                    "成片句新增了原句没有的数值 / 单位「${u.surface}」，请确认依据。"
                )
                quantityHighlights[MeaningSide.EDITED to insQuantityIdx[idx]] = "新增数值 / 单位「${u.surface}」" to true
            }
        }

        // ---------------- 否定词 ----------------
        val deletedNeg = deleted.filter { a[it].kind == MeaningUnitKind.NEGATION }
        val insertedNeg = inserted.filter { b[it].kind == MeaningUnitKind.NEGATION }
        if (deletedNeg.isNotEmpty()) {
            val surfaces = deletedNeg.take(2).joinToString("」「") { a[it].surface }
            addKind(
                MeaningIssueKind.NEGATION_DROPPED,
                "原句里的否定词「$surfaces」在成片句中消失了：肯定 / 否定可能说反（例如「不推荐」变成「推荐」），请重点复核。"
            )
        }
        if (insertedNeg.isNotEmpty()) {
            val surfaces = insertedNeg.take(2).joinToString("」「") { b[it].surface }
            addKind(
                MeaningIssueKind.NEGATION_ADDED,
                "成片句新增了原句没有的否定词「$surfaces」：肯定 / 否定可能说反，请重点复核。"
            )
        }
        if (deletedNeg.isEmpty() && insertedNeg.isEmpty() && origNeg.size != editNeg.size) {
            if (origNeg.size > editNeg.size) {
                addKind(
                    MeaningIssueKind.NEGATION_DROPPED,
                    "原句有 ${origNeg.size} 处否定，成片句只剩 ${editNeg.size} 处：可能有否定被去掉，请复核。"
                )
            } else {
                addKind(
                    MeaningIssueKind.NEGATION_ADDED,
                    "原句有 ${origNeg.size} 处否定，成片句变成 ${editNeg.size} 处：可能有新增否定，请复核。"
                )
            }
        }

        // ---------------- 转折 / 让步 ----------------
        val deletedContrast = deleted.filter {
            a[it].kind == MeaningUnitKind.CONTRAST || a[it].kind == MeaningUnitKind.CONCESSION
        }
        val insertedContrast = inserted.filter {
            b[it].kind == MeaningUnitKind.CONTRAST || b[it].kind == MeaningUnitKind.CONCESSION
        }
        if (deletedContrast.isNotEmpty()) {
            val marker = a[deletedContrast.first()].surface
            val cut = isContrastCut(a, matchedA)
            val deletedAfterMarker = if (cut) contrastTailSurface(a, matchedA) else ""
            if (cut) {
                addKind(
                    MeaningIssueKind.CONTRAST_CUT,
                    "原句在转折「$marker」之后还有内容（如「$deletedAfterMarker」），成片把转折后的部分删掉了：只剩转折前的一面之词，请重点复核。"
                )
            } else {
                addKind(
                    MeaningIssueKind.CONTRAST_DROPPED,
                    "原句有转折「$marker」，成片句里没有这层转折：两边内容的关系可能被弱化或改成并列，请复核。"
                )
            }
        } else if (insertedContrast.isNotEmpty()) {
            val surfaces = insertedContrast.take(2).joinToString("」「") { b[it].surface }
            addKind(
                MeaningIssueKind.CONTRAST_ADDED,
                "成片句新增了原句没有的转折 / 让步「$surfaces」：添加了原话没有的转折关系，请确认。"
            )
        } else if (origContrast.size != editContrast.size) {
            if (origContrast.size > editContrast.size) {
                addKind(
                    MeaningIssueKind.CONTRAST_DROPPED,
                    "原句有 ${origContrast.size} 处转折 / 让步，成片句只剩 ${editContrast.size} 处：可能有转折被去掉，请复核。"
                )
            } else {
                addKind(
                    MeaningIssueKind.CONTRAST_ADDED,
                    "原句有 ${origContrast.size} 处转折 / 让步，成片句变成 ${editContrast.size} 处：可能新增了转折，请确认。"
                )
            }
        }

        // ---------------- 范围限定 / 全称 ----------------
        val deletedRestrict = deleted.filter { a[it].kind == MeaningUnitKind.SCOPE_RESTRICT }
        val insertedRestrict = inserted.filter { b[it].kind == MeaningUnitKind.SCOPE_RESTRICT }
        val deletedAll = deleted.filter { a[it].kind == MeaningUnitKind.SCOPE_UNIVERSAL }
        val insertedAll = inserted.filter { b[it].kind == MeaningUnitKind.SCOPE_UNIVERSAL }
        if (insertedAll.isNotEmpty()) {
            val allSurfaces = b.filter { it.kind == MeaningUnitKind.SCOPE_UNIVERSAL }.take(3).joinToString("」「") { it.surface }
            val restrictSurfaces = origRestrict.take(2).joinToString("」「") { it.surface }
            addKind(
                MeaningIssueKind.SCOPE_EXPANDED,
                if (restrictSurfaces.isNotBlank()) {
                    "原句有范围限定「$restrictSurfaces」，成片改成全称「$allSurfaces」：把局部或个人看到的情况说成了全部，请重点复核。"
                } else {
                    "成片句新增了全称说法「$allSurfaces」（原句没有说得这么满）：范围可能被扩大，请复核。"
                }
            )
        } else if (deletedRestrict.isNotEmpty() || origRestrict.size > editRestrict.size) {
            val restrictSurfaces = origRestrict.take(2).joinToString("」「") { it.surface }
            addKind(
                MeaningIssueKind.SCOPE_RESTRICT_DROPPED,
                "原句的范围限定「$restrictSurfaces」在成片句里被去掉了：本来只说一部分 / 一处，成片可能被理解成更大的范围。"
            )
        }
        if (insertedRestrict.isNotEmpty() && origRestrict.isEmpty()) {
            val restrictSurfaces = insertedRestrict.take(2).joinToString("」「") { b[it].surface }
            addKind(
                MeaningIssueKind.SCOPE_NARROWED,
                "成片句新增了范围限定「$restrictSurfaces」，原句没有限定得这么窄，范围被缩小，请复核。"
            )
        }
        if (deletedAll.isNotEmpty() && insertedAll.isEmpty()) {
            if (!kinds.contains(MeaningIssueKind.SCOPE_NARROWED)) {
                val origAllSurfaces = origAll.take(3).joinToString("」「") { it.surface }
                addKind(
                    MeaningIssueKind.SCOPE_NARROWED,
                    "原句是全称说法「$origAllSurfaces」，成片句不再有对应全称，范围可能被缩小，请复核。"
                )
            }
        }

        // ---------------- 从「没看到」变成「没有」（个人观察 → 客观不存在） ----------------
        val origHasSee = a.any { it.kind == MeaningUnitKind.CONTENT && it.normKey == "w:看到" }
        val editHasSee = b.any { it.kind == MeaningUnitKind.CONTENT && it.normKey == "w:看到" }
        val deletedSee = deleted.any { a[it].kind == MeaningUnitKind.CONTENT && a[it].normKey == "w:看到" }
        if (origHasSee && deletedSee && !editHasSee && origNeg.isNotEmpty() && editNeg.isNotEmpty()) {
            addKind(
                MeaningIssueKind.OBSERVATION_TO_EXISTENCE,
                "原句是「没看到」（个人没有观察到），成片去掉了「看到」、只说「没 / 没有」：从个人观察变成客观不存在，语气更强，请重点复核。"
            )
        }

        // ---------------- 普通字句增删 ----------------
        val delContent = deleted.filter { a[it].kind == MeaningUnitKind.CONTENT }
        val insContent = inserted.filter { b[it].kind == MeaningUnitKind.CONTENT }
        val contentDiff = delContent.size + insContent.size
        if (contentDiff > 0) {
            val deletedText = delContent.take(MAX_CONTENT_X).joinToString("") { a[it].surface }
            val insertedText = insContent.take(MAX_CONTENT_X).joinToString("") { b[it].surface }
            val parts = buildList {
                if (deletedText.isNotBlank()) add("删去「$deletedText」")
                if (insertedText.isNotBlank()) add("新增「$insertedText」")
            }.joinToString("、")
            addKind(
                MeaningIssueKind.TEXT_CHANGED,
                "成片句相对原句$parts（未命中否定 / 转折 / 范围 / 数值单位规则）；如果只是同义精简或错别字修正可跳过，否则请听原声核对。"
            )
        }

        // ---------------- 高亮 ----------------
        highlights += buildHighlights(
            side = MeaningSide.ORIGINAL,
            units = a,
            unmatched = deleted,
            matched = matchedA,
            quantityHighlights = quantityHighlights,
            isOriginal = true
        )
        highlights += buildHighlights(
            side = MeaningSide.EDITED,
            units = b,
            unmatched = inserted,
            matched = matchedB,
            quantityHighlights = quantityHighlights,
            isOriginal = false
        )

        val orderedKinds = KIND_ORDER.filter { kinds.contains(it) }
        val orderedExplanations = orderedKinds.mapNotNull { explanations[it] }
        val risk = riskOf(orderedKinds, contentDiff)
        return MeaningRuleOutcome(
            kinds = orderedKinds,
            explanations = orderedExplanations,
            highlightsOriginal = highlights.filter { it.side == MeaningSide.ORIGINAL }.sortedBy { it.start },
            highlightsEdited = highlights.filter { it.side == MeaningSide.EDITED }.sortedBy { it.start },
            priceDelegatedCount = priceDelegated,
            contentDiffChars = contentDiff,
            risk = risk
        )
    }

    /**
     * 整句原声被剪掉 / 原句从成片消失时，高亮原句里携带立场的词（否定 / 转折 / 范围 / 数值单位），
     * 便于用户一眼看到剪掉的是哪一层意思。
     */
    fun stanceHighlightsForRemoved(text: String, prefix: String = "被剪掉的原声"): List<MeaningHighlight> {
        val analysis = MeaningTextAnalyzer.analyze(text)
        val out = mutableListOf<MeaningHighlight>()
        var idx = 0
        while (idx < analysis.units.size) {
            val u = analysis.units[idx]
            if (!u.isStanceMarker) {
                idx++
                continue
            }
            val mergeSame = u.kind == MeaningUnitKind.SCOPE_UNIVERSAL
            var endIdx = idx
            if (mergeSame) {
                while (endIdx + 1 < analysis.units.size) {
                    val nxt = analysis.units[endIdx + 1]
                    if (nxt.kind != MeaningUnitKind.SCOPE_UNIVERSAL) break
                    endIdx++
                }
            }
            val span = analysis.units.subList(idx, endIdx + 1).joinToString("") { it.surface }
            val label = when (u.kind) {
                MeaningUnitKind.NEGATION -> "$prefix：否定词「${u.surface}」"
                MeaningUnitKind.CONTRAST -> "$prefix：转折「${u.surface}」"
                MeaningUnitKind.CONCESSION -> "$prefix：让步「${u.surface}」"
                MeaningUnitKind.SCOPE_RESTRICT -> "$prefix：范围限定「${u.surface}」"
                MeaningUnitKind.SCOPE_UNIVERSAL -> "$prefix：全称「$span」"
                MeaningUnitKind.QUANTITY -> "$prefix：数值 / 单位「$span」"
                MeaningUnitKind.CONTENT -> "$prefix：「$span」"
            }
            out += MeaningHighlight(MeaningSide.ORIGINAL, analysis.units[idx].start, analysis.units[endIdx].end, label, critical = true)
            idx = endIdx + 1
        }
        return out
    }

    fun riskOf(kinds: List<MeaningIssueKind>, contentDiffChars: Int): MeaningRisk {
        if (kinds.isEmpty()) return MeaningRisk.INFO
        val high = setOf(
            MeaningIssueKind.NEGATION_DROPPED, MeaningIssueKind.NEGATION_ADDED,
            MeaningIssueKind.CONTRAST_CUT, MeaningIssueKind.CONTRAST_DROPPED,
            MeaningIssueKind.SCOPE_EXPANDED, MeaningIssueKind.SCOPE_NARROWED, MeaningIssueKind.SCOPE_RESTRICT_DROPPED,
            MeaningIssueKind.OBSERVATION_TO_EXISTENCE, MeaningIssueKind.NUMBER_CHANGED, MeaningIssueKind.UNIT_CHANGED,
            MeaningIssueKind.SPEECH_CUT, MeaningIssueKind.SUBTITLE_REMOVED
        )
        if (kinds.any { it in high }) return MeaningRisk.HIGH
        if (kinds.any { it == MeaningIssueKind.SPEECH_PARTIALLY_CUT || it == MeaningIssueKind.CONTRAST_ADDED }) return MeaningRisk.MEDIUM
        if (kinds.any { it == MeaningIssueKind.TEXT_CHANGED }) {
            return if (contentDiffChars >= 2) MeaningRisk.MEDIUM else MeaningRisk.LOW
        }
        return if (kinds.any { it == MeaningIssueKind.PICTURE_CHANGED || it == MeaningIssueKind.LOW_CONFIDENCE_TRANSCRIPT }) {
            MeaningRisk.INFO
        } else MeaningRisk.MEDIUM
    }

    // ---------------------------------------------------------------------
    // LCS
    // ---------------------------------------------------------------------

    private fun lcsMatched(a: List<MeaningUnit>, b: List<MeaningUnit>): Pair<BooleanArray, BooleanArray> {
        val n = a.size
        val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (a[i].normKey == b[j].normKey) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }
        val matchedA = BooleanArray(n)
        val matchedB = BooleanArray(m)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i].normKey == b[j].normKey -> {
                    matchedA[i] = true
                    matchedB[j] = true
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        return matchedA to matchedB
    }

    // ---------------------------------------------------------------------
    // 转折裁剪判定
    // ---------------------------------------------------------------------

    /**
     * 原句含转折 / 让步时，判断成片是否把转折后（或让步后）的一整段删掉：
     * - 找到转折标记（优先 CONTRAST，只有让步时用让步词）；
     * - 比较标记之后「实质内容」被删比例：≥ 一半且标记之前保留较多 → 视为切掉转折后内容（CONTRAST_CUT），
     *   否则只是去掉转折词（CONTRAST_DROPPED）。
     */
    private fun isContrastCut(a: List<MeaningUnit>, matchedA: BooleanArray): Boolean {
        val contrastIdx = a.indexOfFirst { it.kind == MeaningUnitKind.CONTRAST }
        val concessionIdx = a.indexOfFirst { it.kind == MeaningUnitKind.CONCESSION }
        val pivot = if (contrastIdx >= 0) contrastIdx else concessionIdx
        if (pivot < 0) return false
        val headStart = if (contrastIdx >= 0 && concessionIdx in 0 until contrastIdx) concessionIdx + 1 else 0
        val headIndices = (headStart until pivot).filter { isSubstantive(a[it]) }
        val tailIndices = (pivot + 1 until a.size).filter { isSubstantive(a[it]) }
        if (tailIndices.isEmpty()) return false
        val tailDeleted = tailIndices.count { !matchedA[it] }
        val headDeleted = headIndices.count { !matchedA[it] }
        val tailMostlyDeleted = tailDeleted * 2 >= tailIndices.size
        val headMostlyKept = headIndices.isEmpty() || headDeleted * 2 < headIndices.size
        return tailMostlyDeleted && headMostlyKept
    }

    private fun contrastTailSurface(a: List<MeaningUnit>, matchedA: BooleanArray): String {
        val contrastIdx = a.indexOfFirst { it.kind == MeaningUnitKind.CONTRAST }
        val concessionIdx = a.indexOfFirst { it.kind == MeaningUnitKind.CONCESSION }
        val pivot = if (contrastIdx >= 0) contrastIdx else concessionIdx
        if (pivot < 0) return ""
        return (pivot + 1 until a.size)
            .filter { !matchedA[it] && a[it].kind != MeaningUnitKind.CONTRAST && a[it].kind != MeaningUnitKind.CONCESSION }
            .take(12)
            .joinToString("") { a[it].surface }
    }

    private fun isSubstantive(u: MeaningUnit): Boolean =
        u.kind != MeaningUnitKind.CONTRAST && u.kind != MeaningUnitKind.CONCESSION

    // ---------------------------------------------------------------------
    // 高亮
    // ---------------------------------------------------------------------

    private fun buildHighlights(
        side: MeaningSide,
        units: List<MeaningUnit>,
        unmatched: List<Int>,
        matched: BooleanArray,
        quantityHighlights: Map<Pair<MeaningSide, Int>, Pair<String, Boolean>>,
        isOriginal: Boolean
    ): List<MeaningHighlight> {
        val out = mutableListOf<MeaningHighlight>()
        val unmatchedSet = unmatched.toSet()
        var idx = 0
        while (idx < units.size) {
            if (idx !in unmatchedSet) {
                idx++
                continue
            }
            val u = units[idx]
            val start = u.start
            // 把连续同类（内容 / 全称 / 价格）的未匹配单元合并成一段高亮
            val mergeable = u.kind == MeaningUnitKind.CONTENT || u.kind == MeaningUnitKind.SCOPE_UNIVERSAL ||
                (u.kind == MeaningUnitKind.QUANTITY && quantityHighlights[side to idx]?.second == false)
            var endIdx = idx
            if (mergeable) {
                while (endIdx + 1 < units.size) {
                    val nxt = units[endIdx + 1]
                    if (endIdx + 1 !in unmatchedSet) break
                    val sameKind = nxt.kind == u.kind
                    val priceMerge = u.kind == MeaningUnitKind.QUANTITY &&
                        quantityHighlights[side to endIdx + 1]?.second == false
                    if (!sameKind || (u.kind == MeaningUnitKind.QUANTITY && !priceMerge)) break
                    endIdx++
                }
            }
            val end = units[endIdx].end
            val rawSpan = units.subList(idx, endIdx + 1).joinToString("") { it.surface }
            val quantLabel = quantityHighlights[side to idx]
            val (label, critical) = when {
                quantLabel != null && !mergeable -> quantLabel
                u.kind == MeaningUnitKind.NEGATION ->
                    if (isOriginal) "否定词「${u.surface}」被去掉" to true else "新增否定词「${u.surface}」" to true
                u.kind == MeaningUnitKind.CONTRAST ->
                    if (isOriginal) "转折词「${u.surface}」被去掉" to true else "新增转折「${u.surface}」" to true
                u.kind == MeaningUnitKind.CONCESSION ->
                    if (isOriginal) "让步词「${u.surface}」被去掉" to true else "新增让步「${u.surface}」" to true
                u.kind == MeaningUnitKind.SCOPE_RESTRICT ->
                    if (isOriginal) "范围限定「${u.surface}」被去掉" to true else "新增限定「${u.surface}」" to true
                u.kind == MeaningUnitKind.SCOPE_UNIVERSAL ->
                    if (isOriginal) "全称词「$rawSpan」被去掉" to true else "扩大范围「$rawSpan」" to true
                u.kind == MeaningUnitKind.QUANTITY ->
                    if (isOriginal) "原句数值 / 单位「$rawSpan」" to true else "成片数值 / 单位「$rawSpan」" to true
                else ->
                    if (isOriginal) "原句「$rawSpan」被去掉" to false else "成片新增「$rawSpan」" to false
            }
            if (end > start) {
                out += MeaningHighlight(side, start, end, label, critical)
            }
            idx = endIdx + 1
        }
        return out
    }
}
