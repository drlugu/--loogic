package cn.edu.csu.loogic.core.commitment.assembly

import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.ConfirmPolicy
import cn.edu.csu.loogic.core.commitment.Evidence
import cn.edu.csu.loogic.core.commitment.ParseReason
import cn.edu.csu.loogic.core.commitment.TimeNormalizer
import cn.edu.csu.loogic.core.commitment.TimeNormalizerFactory
import cn.edu.csu.loogic.core.commitment.TimeParseResult
import java.time.ZoneId

/**
 * 装配器：把**独立的事项列表**与**独立的时间片段列表**绑定成待确认的 [Commitment]。
 *
 * 绑定判定表（只在同一分句内生效）：
 *
 * | 分句内情形 | 结果 |
 * |---|---|
 * | 1 事项 + 1 片段 | 唯一绑定 |
 * | 事项数 = 片段数，且两者严格交替（T I T I / I T I T） | 按顺序配对 |
 * | 数量不等 / 交替被打断 | 该分句事项 `AMBIGUOUS_BINDING`，不猜 |
 * | 有片段、无事项 | `UNBOUND_TIME_SPAN` |
 * | 有事项、无片段 | `time = null`（正常情况） |
 *
 * 定位规则（T3-P3）：
 * - 有 `itemSpan`：校验它在 `quote` 范围内，直接使用；
 * - 无 `itemSpan`：用 [QuoteLocator] 精确查找引文；
 *   - 唯一匹配 → 可信定位；
 *   - 多次匹配 → **定位不可靠**：不绑时间、`needsConfirm`、`Issue(UNRELIABLE_LOCATION)`、身份降级；
 *   - 找不到 → `INVALID_EXTRACTION`。
 *
 * 三条硬规则：不猜、不跨句、不合并；不可靠定位的身份**不得**与其它事项碰撞。
 */
class CommitmentAssembler(
    private val normalizer: TimeNormalizer = TimeNormalizerFactory.create(),
    private val hasher: (String) -> String = ::sha256Hex,
    private val identityIndex: CommitmentIdentityIndex = InMemoryIdentityIndex(),
    private val minConfidence: Float = ConfirmPolicy.DEFAULT_MIN_CONFIDENCE,
) {

    /** 定位结果：可信 / 不可靠。 */
    private data class PlacedItem(
        val index: Int,
        val item: ItemDraft,
        val span: TextSpan?,
        val position: Int,
        val reliable: Boolean,
        val ordinal: Int,
    )

    fun assemble(
        input: ExtractionInput,
        output: ExtractionOutput,
        nowMillis: Long,
    ): AssemblyResult {
        requireBasic(input, nowMillis)

        val issues = mutableListOf<AssemblyIssue>()
        val notices = mutableListOf<AssemblyNotice>()
        val unbound = mutableListOf<TextSpan>()

        // 1. 校验事项与片段
        val items = mutableListOf<ItemDraft>()
        output.items.forEach { item ->
            val problem = validateItem(input, item)
            if (problem == null) {
                items += item
            } else {
                issues += AssemblyIssue(AssemblyIssueCode.INVALID_EXTRACTION, input.messageId, item.itemSpan, problem)
            }
        }

        val spans = mutableListOf<TimeSpanDraft>()
        output.timeSpans.forEach { span ->
            val problem = validateSpan(input, span)
            if (problem == null) {
                spans += span
            } else {
                issues += AssemblyIssue(AssemblyIssueCode.INVALID_EXTRACTION, input.messageId, span.timeSpan, problem)
                if (span.timeSpan.start in 0 until input.text.length) {
                    unbound += span.timeSpan
                    issues += AssemblyIssue(AssemblyIssueCode.UNBOUND_TIME_SPAN, input.messageId, span.timeSpan, "片段无效，无主")
                }
            }
        }

        // 2. 定位：itemSpan 优先；否则按引文唯一匹配；多次匹配判不可靠
        val placed = mutableListOf<PlacedItem>()
        var unreliableOrdinal = 0
        items.forEachIndexed { index, item ->
            val span = item.itemSpan
            if (span != null) {
                placed += PlacedItem(index, item, span, span.start, reliable = true, ordinal = -1)
            } else {
                when (val location = QuoteLocator.locate(input.text, item.quote)) {
                    is QuoteLocation.Unique -> {
                        placed += PlacedItem(index, item, location.span, location.span.start, reliable = true, ordinal = -1)
                    }

                    is QuoteLocation.Multiple -> {
                        placed += PlacedItem(index, item, null, -1, reliable = false, ordinal = unreliableOrdinal)
                        issues += AssemblyIssue(
                            AssemblyIssueCode.UNRELIABLE_LOCATION,
                            input.messageId,
                            null,
                            "引文在原文中出现 ${location.count} 次，无法唯一定位，已降级为不可靠",
                        )
                        unreliableOrdinal++
                    }

                    QuoteLocation.NotFound -> {
                        issues += AssemblyIssue(
                            AssemblyIssueCode.INVALID_EXTRACTION,
                            input.messageId,
                            null,
                            "无法在原文中定位证据：${item.quote.take(12)}",
                        )
                    }
                }
            }
        }

        // 3. 去重：可信事项按"位置+内容"；不可靠事项一律保留（不能因相同引文合并）
        val reliable = placed.filter { it.reliable }
            .distinctBy { "span:${it.span!!.start}-${it.span!!.endExclusive}|${normalizeWhat(it.item.what)}" }
        val unreliable = placed.filter { !it.reliable }
        val finalItems = (reliable + unreliable).sortedBy { it.index }

        // 4. 片段去重 → 排除重叠 → 合并连接符相邻
        val dedupedSpans = spans.distinctBy { it.timeSpan }.sortedBy { it.timeSpan.start }
        val (cleanSpans, overlapped) = splitOverlaps(dedupedSpans)
        overlapped.forEach { span ->
            issues += AssemblyIssue(
                AssemblyIssueCode.INVALID_EXTRACTION,
                input.messageId,
                span.timeSpan,
                "时间片段与另一片段重叠，边界无法确定",
            )
            unbound += span.timeSpan
            issues += AssemblyIssue(AssemblyIssueCode.UNBOUND_TIME_SPAN, input.messageId, span.timeSpan, "重叠片段已排除")
        }
        val uniqueSpans = mergeConnectedSpans(cleanSpans, input.text)

        // 5. 分句与绑定（只有可信事项参与）
        val itemClauses = reliable.groupBy { clauseIndex(input.text, it.position) }
        val spanClauses = uniqueSpans.groupBy { clauseIndex(input.text, it.timeSpan.start) }

        val boundTo = mutableMapOf<Int, TimeSpanDraft>()   // PlacedItem.index -> span
        val ambiguous = mutableSetOf<Int>()

        (itemClauses.keys + spanClauses.keys).sorted().forEach { clause ->
            val clauseItems = itemClauses[clause].orEmpty()
            val clauseSpans = spanClauses[clause].orEmpty()

            if (clauseItems.isEmpty()) {
                clauseSpans.forEach { span ->
                    unbound += span.timeSpan
                    issues += AssemblyIssue(
                        AssemblyIssueCode.UNBOUND_TIME_SPAN,
                        input.messageId,
                        span.timeSpan,
                        "分句内只有时间，没有事项",
                    )
                }
                return@forEach
            }
            if (clauseSpans.isEmpty()) return@forEach

            val pairing = pair(input, clauseItems, clauseSpans)
            if (pairing != null) {
                pairing.forEach { (placedItem, span) -> boundTo[placedItem.index] = span }
            } else {
                clauseItems.forEach { placedItem ->
                    ambiguous += placedItem.index
                    issues += AssemblyIssue(
                        AssemblyIssueCode.AMBIGUOUS_BINDING,
                        input.messageId,
                        placedItem.span,
                        "分句内事项与时间无法唯一对应",
                    )
                }
            }
        }

        // 5.5 跨句继承：只有"显式指代词 + 紧邻上一分句恰好一个直接绑定的时间"才继承
        val clauseBounds = clauseRanges(input.text)
        val boundByClause = mutableMapOf<Int, MutableList<Int>>()
        boundTo.forEach { (itemIndex, span) ->
            boundByClause.getOrPut(clauseIndex(input.text, span.timeSpan.start)) { mutableListOf() } += itemIndex
        }
        val inheritedFrom = mutableMapOf<Int, Int>()   // itemIndex -> 源 itemIndex
        reliable.sortedBy { it.index }.forEach { placedItem ->
            if (placedItem.index in boundTo) return@forEach
            val clause = clauseIndex(input.text, placedItem.position)
            val clauseText = clauseBounds.getOrNull(clause)?.slice(input.text).orEmpty()
            val cue = CUE_WORDS.firstOrNull { clauseText.contains(it) } ?: return@forEach

            val previousBound = boundByClause[clause - 1].orEmpty()
            if (previousBound.size == 1) {
                inheritedFrom[placedItem.index] = previousBound.single()
                notices += AssemblyNotice(
                    AssemblyNoticeCode.INHERITED_TIME,
                    input.messageId,
                    "按指代词「$cue」继承紧邻上一分句的时间",
                )
            } else {
                ambiguous += placedItem.index
                issues += AssemblyIssue(
                    AssemblyIssueCode.AMBIGUOUS_BINDING,
                    input.messageId,
                    placedItem.span,
                    "出现指代词「$cue」，但上一分句没有唯一可继承的时间",
                )
            }
        }

        // 6. 逐事项装配
        val commitments = mutableListOf<Commitment>()
        val timeDetails = mutableMapOf<String, TimeDetail>()
        var weakUsed = false
        val parseCache = mutableMapOf<TimeSpanDraft, TimeParseResult>()

        fun timeOf(span: TimeSpanDraft): TimeParseResult =
            parseCache.getOrPut(span) { normalizer.parse(span.timeText, input.receivedAtMillis, input.zoneId) }

        finalItems.forEach { placedItem ->
            val item = placedItem.item
            val directSpan = boundTo[placedItem.index]
            val inheritedSource = inheritedFrom[placedItem.index]
            val time: TimeParseResult? = when {
                directSpan != null -> timeOf(directSpan)
                inheritedSource != null -> boundTo[inheritedSource]?.let { timeOf(it) }
                else -> null
            }
            val inherited = inheritedSource != null

            val identity = identityOf(input, placedItem, directSpan)
            val key = hasher(identity.identity)
            val existing = identityIndex.find(key)

            if (existing != null) {
                if (existing.identity == identity.identity) {
                    notices += AssemblyNotice(AssemblyNoticeCode.DUPLICATE_IGNORED, input.messageId, "重复装配，返回首次结果")
                } else {
                    issues += AssemblyIssue(
                        AssemblyIssueCode.IDENTITY_COLLISION,
                        input.messageId,
                        placedItem.span,
                        "身份冲突：哈希相同但身份元组不同（已有=${existing.messageId}，新=${identity.messageId}）",
                    )
                }
                return@forEach
            }

            val evidence = Evidence(
                messageId = input.messageId,
                quote = item.quote,
                messageReceivedAtMillis = input.receivedAtMillis,
                conversationKey = input.conversationKey?.takeIf { it.isNotBlank() } ?: UNKNOWN_CONVERSATION,
                sender = input.sender,
                sourcePackage = input.sourcePackage,
            )

            val provisional = Commitment(
                id = key,
                direction = item.direction,
                owner = item.owner,
                what = item.what,
                time = time?.expr,
                evidence = evidence,
                confidence = item.confidence,
                needsConfirm = true,
                status = CommitmentStatus.CANDIDATE,
                extractedAtMillis = nowMillis,
                condition = item.condition,
                place = item.place,
            )

            val needsConfirm = !placedItem.reliable ||
                inherited ||
                ConfirmPolicy.requiresConfirm(provisional, minConfidence) ||
                time == null ||
                time.needsConfirmation ||
                time.alternatives.isNotEmpty() ||
                time.reason == ParseReason.MULTIPLE_EXPRESSIONS ||
                placedItem.index in ambiguous

            identityIndex.store(key, identity)
            if (identity.weak) weakUsed = true

            val stored = provisional.copy(needsConfirm = needsConfirm)
            commitments += stored
            time?.let { timeDetails[stored.id] = TimeDetail(reason = it.reason, alternatives = it.alternatives) }
        }

        if (weakUsed) {
            notices += AssemblyNotice(AssemblyNoticeCode.WEAK_IDENTITY, input.messageId, "存在弱身份事项（会话缺失或定位不可靠），不参与跨消息持久化")
        }

        return AssemblyResult(
            commitments = commitments,
            issues = issues,
            notices = notices,
            unboundSpans = unbound.distinct(),
            timeDetails = timeDetails,
        )
    }

    /** T3-P1 兼容入口：草案自带时间片段，转成"独立事项 + 独立片段"后走同一算法。 */
    fun assemble(
        input: ExtractionInput,
        drafts: List<ExtractionDraft>,
        nowMillis: Long,
    ): AssemblyResult {
        val output = object : DraftExtractor {
            override fun extract(input: ExtractionInput): List<ExtractionDraft> = drafts
        }.asBindingExtractor().extract(input)
        return assemble(input, output, nowMillis)
    }

    // ---- 绑定 ----

    private fun pair(
        input: ExtractionInput,
        items: List<PlacedItem>,
        spans: List<TimeSpanDraft>,
    ): List<Pair<PlacedItem, TimeSpanDraft>>? {
        if (items.size != spans.size) return null

        val markers = mutableListOf<Marker>()
        items.forEach { markers += Marker(it.position, placed = it) }
        spans.forEach { markers += Marker(it.timeSpan.start, span = it) }
        markers.sortBy { it.position }

        for (i in 1 until markers.size) {
            if (markers[i].kind == markers[i - 1].kind) return null
        }

        val pairs = mutableListOf<Pair<PlacedItem, TimeSpanDraft>>()
        var i = 0
        while (i < markers.size) {
            val first = markers[i]
            val second = markers[i + 1]
            val item = first.placed ?: second.placed
            val span = first.span ?: second.span
            if (item == null || span == null) return null
            pairs += item to span
            i += 2
        }
        return pairs
    }

    private data class Marker(
        val position: Int,
        val placed: PlacedItem? = null,
        val span: TimeSpanDraft? = null,
    ) {
        val kind: Char get() = if (placed != null) 'I' else 'T'
    }

    /** 重叠片段一律排除：边界无法确定时不参与绑定，并留下可诊断记录。 */
    private fun splitOverlaps(spans: List<TimeSpanDraft>): Pair<List<TimeSpanDraft>, List<TimeSpanDraft>> {
        val dropped = mutableSetOf<TimeSpanDraft>()
        for (i in 1 until spans.size) {
            if (spans[i - 1].timeSpan.overlaps(spans[i].timeSpan)) {
                dropped += spans[i - 1]
                dropped += spans[i]
            }
        }
        return spans.filter { it !in dropped } to dropped.toList().sortedBy { it.timeSpan.start }
    }

    /** 相邻且只被连接符分隔的片段合并成一个时间段（例如"9点到11点"被抽成两段）。 */
    private fun mergeConnectedSpans(spans: List<TimeSpanDraft>, text: String): List<TimeSpanDraft> {
        if (spans.isEmpty()) return spans
        val merged = mutableListOf<TimeSpanDraft>()
        var current = spans.first()

        for (i in 1 until spans.size) {
            val next = spans[i]
            val gapStart = current.timeSpan.endExclusive
            val gap = if (gapStart <= next.timeSpan.start) {
                text.substring(gapStart, next.timeSpan.start).trim()
            } else {
                ""
            }
            if (gap in CONNECTORS) {
                val start = current.timeSpan.start
                val endExclusive = next.timeSpan.endExclusive
                current = TimeSpanDraft(
                    timeText = text.substring(start, endExclusive),
                    quote = current.quote,
                    timeSpan = TextSpan(start, endExclusive),
                    confidence = minOf(current.confidence, next.confidence),
                )
            } else {
                merged += current
                current = next
            }
        }
        merged += current
        return merged
    }

    // ---- 校验 ----

    private fun requireBasic(input: ExtractionInput, nowMillis: Long) {
        require(input.messageId.isNotBlank()) { "装配输入缺少 messageId" }
        require(input.text.isNotBlank()) { "装配输入缺少原文" }
        require(input.receivedAtMillis > 0L) { "装配输入的消息时间无效：${input.receivedAtMillis}" }
        require(input.zoneId in ZoneId.getAvailableZoneIds()) { "装配输入的时区无效：${input.zoneId}" }
        require(nowMillis > 0L) { "装配时间必须有效：$nowMillis" }
    }

    private fun validateItem(input: ExtractionInput, item: ItemDraft): String? {
        if (item.what.isBlank()) return "事项内容为空"
        if (item.quote.isBlank()) return "事项证据为空"
        if (!input.text.contains(item.quote)) return "事项证据不是原文子串"
        if (item.confidence !in 0f..1f) return "事项置信度越界：${item.confidence}"
        item.itemSpan?.let { span ->
            if (span.start > input.text.length || span.endExclusive > input.text.length) {
                return "事项位置越界：$span"
            }
            if (span.isEmpty) return "事项位置为空区间"
            if (!item.quote.contains(span.slice(input.text))) return "事项位置与证据不一致"
        }
        return null
    }

    private fun validateSpan(input: ExtractionInput, span: TimeSpanDraft): String? {
        if (span.timeText.isBlank()) return "时间片段为空"
        if (span.confidence !in 0f..1f) return "时间片段置信度越界：${span.confidence}"
        val range = span.timeSpan
        if (range.start > input.text.length || range.endExclusive > input.text.length) {
            return "时间片段位置越界：$range"
        }
        if (range.isEmpty) return "时间片段为空区间"
        if (range.slice(input.text) != span.timeText) {
            return "时间片段与原文不一致"
        }
        return null
    }

    // ---- 身份 ----

    private fun identityOf(input: ExtractionInput, placedItem: PlacedItem, span: TimeSpanDraft?): IdentityRecord {
        val item = placedItem.item
        val normalized = normalizeWhat(item.what)

        if (!placedItem.reliable) {
            // 定位不可靠：用"消息内稳定序号"区分，禁止跨消息去重
            val identity = "unlocated|${input.messageId}|${placedItem.ordinal}|$normalized"
            return IdentityRecord(
                identity = identity,
                sourcePackage = input.sourcePackage ?: UNKNOWN_SOURCE,
                conversationKey = input.conversationKey ?: "",
                messageId = input.messageId,
                spanStart = -1,
                spanEndExclusive = -1,
                normalizedWhat = normalized,
                weak = true,
            )
        }

        val weak = input.conversationKey.isNullOrBlank() || input.conversationKey == WEAK_CONVERSATION
        val source = input.sourcePackage ?: UNKNOWN_SOURCE
        val start = span?.timeSpan?.start ?: placedItem.span?.start ?: -1
        val end = span?.timeSpan?.endExclusive ?: placedItem.span?.endExclusive ?: -1

        val identity = if (weak) {
            "weak|${input.messageId}|$start|$end|$normalized"
        } else {
            "strong|$source|${input.conversationKey}|${input.messageId}|$start|$end|$normalized"
        }

        return IdentityRecord(
            identity = identity,
            sourcePackage = source,
            conversationKey = input.conversationKey ?: "",
            messageId = input.messageId,
            spanStart = start,
            spanEndExclusive = end,
            normalizedWhat = normalized,
            weak = weak,
        )
    }

    private fun clauseIndex(text: String, offset: Int): Int {
        var index = 0
        for (i in 0 until offset.coerceIn(0, text.length)) {
            if (text[i] in CLAUSE_DELIMITERS) index++
        }
        return index
    }

    /** 按分句结束符切出的区间列表（与 [clauseIndex] 的编号一致）。 */
    private fun clauseRanges(text: String): List<TextSpan> {
        val ranges = mutableListOf<TextSpan>()
        var start = 0
        for (i in text.indices) {
            if (text[i] in CLAUSE_DELIMITERS) {
                ranges += TextSpan(start, i)
                start = i + 1
            }
        }
        ranges += TextSpan(start, text.length)
        return ranges
    }

    private companion object {
        val CLAUSE_DELIMITERS = setOf('。', '；', '！', '？', '\n', '\r')
        val CONNECTORS = setOf("到", "至", "-", "~", "—")
        /** 允许跨句继承的显式指代词；没有这些词一律不继承。 */
        val CUE_WORDS = listOf("同上", "也是", "同样", "照旧", "一样")
        const val WEAK_CONVERSATION = "user-provided"
        const val UNKNOWN_CONVERSATION = "unknown"
        const val UNKNOWN_SOURCE = "unknown-source"
    }
}

/** 状态边界自检：装配结果里不得出现已确认/已排期的承诺。 */
internal fun AssemblyResult.assertOnlyCandidates(): AssemblyResult = apply {
    commitments.forEach { commitment ->
        require(commitment.status == CommitmentStatus.CANDIDATE) {
            "装配阶段只能产出 CANDIDATE，出现：${commitment.status.label}"
        }
    }
}
