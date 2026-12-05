package cn.edu.csu.loogic.core.commitment.extract

import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.Owner
import cn.edu.csu.loogic.core.commitment.TextNormalization
import cn.edu.csu.loogic.core.commitment.assembly.BindingExtractor
import cn.edu.csu.loogic.core.commitment.assembly.ExtractionInput
import cn.edu.csu.loogic.core.commitment.assembly.ExtractionOutput
import cn.edu.csu.loogic.core.commitment.assembly.ItemDraft
import cn.edu.csu.loogic.core.commitment.assembly.TextSpan
import cn.edu.csu.loogic.core.commitment.assembly.TimeSpanDraft
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * M2 规则抽取器（纯 JVM，无模型、无网络）。
 *
 * 职责边界（与 T3 设计一致）：
 * - 只识别**事项**与**时间片段**，不判断时间属于谁、不解析时间；
 * - 事项与时间片段分开输出，交由装配器绑定。
 *
 * 抽取策略（规则版 MVP）：
 * 1. 按分句（。；！？换行）与顿号/逗号切段；
 * 2. 用 [TimeSpanScanner] 在整条消息里找出时间片段（含"前/内"等截止后缀）；
 * 3. 每一段去掉时间片段后若还剩"动作性内容"且含承诺线索词，就产出一个事项；
 * 4. 方向/责任人按人称线索判断：含"你/您"→ OTHER，责任人取发送者；否则 ME/Self。
 *
 * 明确不做：语义消歧、指代消解、多句合并 —— 这些留给装配器与后续模型版本。
 */
class RuleBasedExtractor(
    private val cues: List<String> = DEFAULT_CUES,
    private val modals: List<String> = DEFAULT_MODALS,
) : BindingExtractor {

    override fun extract(input: ExtractionInput): ExtractionOutput {
        val normalized = TextNormalization.normalize(input.text)
        val baseDate = Instant.ofEpochMilli(input.receivedAtMillis).atZone(ZoneId.of(input.zoneId)).toLocalDate()
        val timeMatches = TimeSpanScanner.scan(normalized, baseDate)

        val items = mutableListOf<ItemDraft>()
        splitSegments(normalized).forEach { segment ->
            val inside = timeMatches.filter {
                it.span.start >= segment.start && it.span.endExclusive <= segment.endExclusive
            }
            val residual = subtract(segment, inside)
            if (residual == null) return@forEach

            val raw = normalized.substring(residual.start, residual.endExclusive).trim()
            val cleaned = cleanWhat(raw)
            if (cleaned.isEmpty()) return@forEach
            if (!containsCue(cleaned) && !containsModal(normalized.substring(segment.start, segment.endExclusive))) return@forEach
            if (isQuestion(normalized, segment)) return@forEach

            val (direction, owner) = directionOf(normalized.substring(segment.start, segment.endExclusive), input.sender)
            items += ItemDraft(
                what = cleaned,
                quote = input.text.substring(segment.start, segment.endExclusive).trim(),
                itemSpan = TextSpan(residual.start, residual.endExclusive),
                confidence = if (inside.isNotEmpty()) 0.85f else 0.7f,
                direction = direction,
                owner = owner,
            )
        }

        // 没有事项就没有可绑定对象：时间片段也不输出，避免"有时间的空承诺"
        if (items.isEmpty()) return ExtractionOutput()

        val spans = timeMatches.map { match ->
            TimeSpanDraft(
                // 必须用**原文**切片：归一化只用于扫描，不能改变证据文本
                timeText = input.text.substring(match.span.start, match.span.endExclusive),
                quote = input.text,
                timeSpan = match.span,
                confidence = 0.9f,
            )
        }

        return ExtractionOutput(items = items.distinctBy { "${it.itemSpan}|${it.what}" }, timeSpans = spans)
    }

    // ---- 分段 ----

    private data class Segment(val start: Int, val endExclusive: Int)

    private fun splitSegments(text: String): List<Segment> {
        val segments = mutableListOf<Segment>()
        var start = 0
        for (i in text.indices) {
            if (text[i] in SEGMENT_DELIMITERS) {
                if (i > start) segments += Segment(start, i)
                start = i + 1
            }
        }
        if (start < text.length) segments += Segment(start, text.length)
        return segments
    }

    /** 从区间里挖掉时间片段，返回最长的一段非时间文本；全被时间占满则返回 null。 */
    private fun subtract(segment: Segment, holes: List<TimeSpanScanner.TimeMatch>): Segment? {
        if (holes.isEmpty()) return segment
        val sorted = holes.sortedBy { it.span.start }
        val pieces = mutableListOf<Segment>()
        var cursor = segment.start
        sorted.forEach { hole ->
            if (hole.span.start > cursor) pieces += Segment(cursor, hole.span.start)
            cursor = maxOf(cursor, hole.span.endExclusive)
        }
        if (cursor < segment.endExclusive) pieces += Segment(cursor, segment.endExclusive)

        return pieces.maxByOrNull { it.endExclusive - it.start }?.takeIf { it.endExclusive - it.start >= 1 }
    }

    // ---- 文本清理 ----

    private fun cleanWhat(raw: String): String =
        raw.replace(LEADING_FILLER, "").replace(TRAILING_PARTICLE, "").trim(' ', '，', ',', '、', '。', '.', '；', ';')

    private fun containsCue(text: String): Boolean = cues.any { text.contains(it) }

    private fun containsModal(text: String): Boolean = modals.any { text.contains(it) }

    private fun isQuestion(text: String): Boolean =
        text.trimEnd().endsWith("吗") || text.contains("？") || text.contains("?")

    /**
     * 问句判断：分句时问号被当成分隔符切掉了，所以除看段内文本外，
     * 还要看紧跟在段末尾的那个字符是不是问号（例如「这周日一起吃个饭？」）。
     */
    private fun isQuestion(normalized: String, segment: Segment): Boolean {
        if (isQuestion(normalized.substring(segment.start, segment.endExclusive))) return true
        return segment.endExclusive < normalized.length && normalized[segment.endExclusive] in QUESTION_MARKS
    }

    private fun directionOf(segment: String, sender: String?): Pair<CommitmentDirection, Owner> {
        val text = segment.trim()
        // 句首是第一人称（我/我们/咱们）时，即使句中出现"你"（如"我给你答复"），
        // 也是"我答应你"，责任人仍是我；不能因为看到"你"就判成对方承诺。
        if (SELF_SUBJECT_PREFIXES.any { text.startsWith(it) }) {
            return CommitmentDirection.ME to Owner.Self
        }
        return if (text.contains("你") || text.contains("您")) {
            CommitmentDirection.OTHER to Owner.Person(sender ?: "对方")
        } else {
            CommitmentDirection.ME to Owner.Self
        }
    }

    companion object {
        private val SEGMENT_DELIMITERS = setOf('。', '；', '！', '？', '\n', '\r', '，', ',', '、', ';')

        /** 分句分隔符里的问号（全角/半角）。 */
        private val QUESTION_MARKS = setOf('？', '?')

        /** 句首第一人称：出现"你"也仍是我方承诺。 */
        private val SELF_SUBJECT_PREFIXES = listOf("我们", "咱们", "我")

        private val LEADING_FILLER = Regex(
            "^(?:我们|咱们|大家|你|您|我|他|她|记得|别忘了|别忘|要|需要|得|请|帮忙|帮我|帮|把|将|麻烦|还得|还要|先|再|就|那|麻烦你|到时候|到时候记得)+",
        )
        private val TRAILING_PARTICLE = Regex("(?:一下|吧|哦|啊|哈|呢|了|啦|呀|嘛)+$")

        /** 动作性线索词：出现任一即认为该段在描述"要做的事"。 */
        val DEFAULT_CUES: List<String> = listOf(
            "交", "提交", "发", "发送", "完成", "准备", "做", "写", "整理", "开会", "评审",
            "参加", "见", "约", "回复", "答复", "确认", "带", "买", "还", "提醒", "安排", "负责",
            "处理", "检查", "更新", "汇报", "报", "上传", "下载", "打印", "签字", "对接",
            "联系", "通知", "补充", "修改", "复盘", "交付", "验收", "面谈", "讨论",
            "吃饭", "吃", "见", "拿", "取", "寄", "送",
        )

        /** 情态/祈使线索：即使没有动作词，也可能是一条待办。 */
        val DEFAULT_MODALS: List<String> = listOf(
            "记得", "别忘了", "别忘", "要", "需要", "得", "请", "帮忙", "帮我", "麻烦",
        )
    }
}

/**
 * 时间片段扫描器：只负责"这段文字像不像时间"，不解释具体时刻。
 *
 * 覆盖：绝对日期、相对日、周几、月底、N 天内、时段 + 时刻、纯时刻，以及"前/内"等截止后缀。
 */
internal object TimeSpanScanner {

    data class TimeMatch(val span: TextSpan)

    private val patterns: List<Regex> = listOf(
        Regex("""\d{4}\s*年\s*\d{1,2}\s*月\s*\d{1,2}\s*[日号]"""),
        Regex("""\d{4}\s*[-/.]\s*\d{1,2}\s*[-/.]\s*\d{1,2}"""),
        Regex("""今天|明天|后天|大后天|今晚|今早"""),
        Regex("""(?:本|下|这|上)?(?:周|星期)[一二三四五六日天]"""),
        Regex("""周末"""),
        Regex("""(?:\d{1,2}|[一二三四五六七八九十]{1,2})\s*天内"""),
        Regex(
            """(?:凌晨|早上|早晨|上午|中午|下午|傍晚|晚上)\s*""" +
                """(?:\d{1,2}\s*[:：]\s*\d{1,2}|\d{1,2}\s*点(?:\s*\d{1,2}\s*分|半)?|[一二三四五六七八九十两]{1,3}\s*点(?:\s*\d{1,2}\s*分|半)?)?""",
        ),
        Regex("""\d{1,2}\s*[:：]\s*\d{1,2}"""),
        Regex("""[一二三四五六七八九十两\d]{1,3}\s*点(?:\s*\d{1,2}\s*分|半)?"""),
        Regex("""月底|月末"""),
        Regex("""尽快|有空|抽空|回头"""),
    )

    private val suffix = Regex("""^(?:之前|以前|前|内)""")
    private val connectors = setOf("到", "至", "-", "~", "—")

    fun scan(normalized: String, baseDate: LocalDate): List<TimeMatch> {
        val raw = mutableListOf<TimeMatch>()

        patterns.forEach { pattern ->
            pattern.findAll(normalized).forEach { match ->
                var start = match.range.first
                var end = match.range.last + 1
                // 截止后缀并入时间片段（"周五前""三天内"）
                val tail = normalized.substring(end)
                suffix.find(tail)?.let { end += it.value.length }
                // 时段后面的"的"属于修饰，不并入
                raw += TimeMatch(TextSpan(start, end))
            }
        }

        return merge(raw.sortedBy { it.span.start }, normalized)
    }

    private fun merge(matches: List<TimeMatch>, text: String): List<TimeMatch> {
        if (matches.isEmpty()) return matches
        val merged = mutableListOf<TimeMatch>()
        var current = matches.first()

        for (i in 1 until matches.size) {
            val next = matches[i]
            val gapStart = current.span.endExclusive
            val gap = if (gapStart <= next.span.start) text.substring(gapStart, next.span.start).trim() else ""
            val overlap = next.span.start < current.span.endExclusive
            val adjacent = next.span.start == current.span.endExclusive
            // 纯空白或连接符都可以合并：日期与时刻之间的空格属于同一个时间表达
            val connected = gap.isEmpty() || gap in connectors

            if (overlap || adjacent || connected) {
                current = TimeMatch(TextSpan(current.span.start, maxOf(current.span.endExclusive, next.span.endExclusive)))
            } else {
                merged += current
                current = next
            }
        }
        merged += current
        return merged
    }
}
