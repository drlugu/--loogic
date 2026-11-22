package cn.edu.csu.loogic.core.commitment

/**
 * 时刻表达扫描（P2）。
 *
 * 能认：`09:30`、`9点`、`九点半`（刻意不认，见下）、`下午三点`、`9点到11点`、`09:00-11:00`。
 * 明确不认、但要知道"这里有时间、只是说不清"的：`三点半`、`点多`、`9点前`、`9点以后`
 * —— 这些会置 `unsupported = true`，让上层回退成"需确认"，而不是悄悄丢掉时刻只留日期。
 *
 * 中文数字只支持 0–24 的常见写法（九、十、十一、二十三、两）。
 */
internal object TimeRules {

    sealed interface TimeHit {
        val index: Int
        val raw: String
    }

    /** 单个钟点。`hasMinute = false` 表示整点（"9 点"），语义是"9 点这一小时"。 */
    data class ClockHit(
        override val index: Int,
        override val raw: String,
        val hour: Int,
        val minute: Int,
        val hasMinute: Boolean,
    ) : TimeHit

    /** 起止范围，例如"9点到11点"。 */
    data class RangeHit(
        override val index: Int,
        override val raw: String,
        val startHour: Int,
        val startMinute: Int,
        val endHour: Int,
        val endMinute: Int,
    ) : TimeHit

    /** 只有时段，例如"明天下午"。 */
    data class PeriodHit(
        override val index: Int,
        override val raw: String,
        val period: DayPeriod,
    ) : TimeHit

    data class Scan(
        val hits: List<TimeHit>,
        /** 有"说不清"的时间（三点半、点多、9 点以后…），只能整体回退。 */
        val unsupported: Boolean,
        /** 有数值上不成立的时间（25:90、24 点…），属于无效输入而不是格式不支持。 */
        val invalid: Boolean = false,
    )

    private val token = Regex(
        "(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上)?\\s*" +
            "(?:(\\d{1,2}):(\\d{1,2})|(\\d{1,3}|[零一二三四五六七八九十两]{1,3})\\s*点\\s*(?:(\\d{1,2})\\s*分)?)",
    )

    private val periodOnly = Regex("凌晨|早上|早晨|上午|中午|下午|傍晚|晚上")

    private val connectors = setOf("到", "至", "-", "~")

    /** 紧跟在这些字后面的钟点，P2 表达不了（半点、约数、截止/之后）。 */
    private val blockers = setOf('半', '刻', '多', '左', '前', '之', '以', '后')

    private data class Parsed(
        val start: Int,
        val end: Int,
        val hour: Int,
        val minute: Int,
        val hasMinute: Boolean,
        val raw: String,
    )

    fun scan(normalized: String, allowBlockers: Boolean = false): Scan {
        val parsed = mutableListOf<Parsed>()
        var unsupported = false
        var invalid = false

        token.findAll(normalized).forEach { match ->
            val period = match.groupValues[1].takeIf { it.isNotEmpty() }?.let { DayPeriod.fromLabel(it) }
            val hasMinuteTime = match.groupValues[2].isNotEmpty()
            val minuteText = if (hasMinuteTime) match.groupValues[3] else match.groupValues[5]
            val numberText = if (hasMinuteTime) match.groupValues[2] else match.groupValues[4]

            val hour = parseNumber(numberText)
            val minute = if (minuteText.isEmpty()) 0 else minuteText.toIntOrNull()

            if (hour == null || minute == null) {
                unsupported = true
                return@forEach
            }
            if (hour !in 0..23 || minute !in 0..59) {
                invalid = true
                return@forEach
            }
            val adjustedHour = adjustHour(hour, period)
            if (adjustedHour == null) {
                unsupported = true
                return@forEach
            }

            var cursor = match.range.last + 1
            while (cursor < normalized.length && normalized[cursor].isWhitespace()) cursor++
            if (!allowBlockers && cursor < normalized.length && normalized[cursor] in blockers) {
                unsupported = true
                return@forEach
            }

            parsed += Parsed(match.range.first, match.range.last, adjustedHour, minute, hasMinuteTime, match.value)
        }

        // 合并"到/至/-/~"连接的起止
        val hits = mutableListOf<TimeHit>()
        var index = 0
        while (index < parsed.size) {
            val current = parsed[index]
            val next = parsed.getOrNull(index + 1)
            if (next != null) {
                val between = normalized.substring(current.end + 1, next.start).trim()
                if (between in connectors) {
                    hits += RangeHit(
                        index = current.start,
                        raw = normalized.substring(current.start, next.end + 1),
                        startHour = current.hour,
                        startMinute = current.minute,
                        endHour = next.hour,
                        endMinute = next.minute,
                    )
                    index += 2
                    continue
                }
            }
            hits += ClockHit(
                index = current.start,
                raw = normalized.substring(current.start, current.end + 1),
                hour = current.hour,
                minute = current.minute,
                hasMinute = current.hasMinute,
            )
            index++
        }

        // 没有被任何钟点吞掉的时段词（"明天下午"里的"下午"）
        periodOnly.findAll(normalized).forEach { match ->
            val insideToken = parsed.any { match.range.first in it.start..it.end }
            if (!insideToken) {
                val period = DayPeriod.fromLabel(match.value) ?: return@forEach
                hits += PeriodHit(match.range.first, match.value, period)
            }
        }

        return Scan(
            hits = hits.sortedBy { it.index },
            unsupported = !allowBlockers && (unsupported || vagueMarker.containsMatchIn(normalized)),
            invalid = invalid,
        )
    }

    /**
     * "几点""点多""点半"这类词说明文本里**确实提到了钟点**，但我们取不到可用数字。
     * 出现它们时不能当作"没有时间"，否则"明天几点见"会被降级成"明天一整天"。
     */
    private val vagueMarker = Regex("""几点|点[多半许]""")

    private fun parseNumber(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        if (raw == "两") return 2
        val digits = mapOf(
            '零' to 0, '一' to 1, '二' to 2, '三' to 3, '四' to 4,
            '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        return when {
            raw == "十" -> 10
            raw.length == 2 && raw[0] == '十' -> digits[raw[1]]?.plus(10)
            raw.length == 2 && raw[1] == '十' -> digits[raw[0]]?.times(10)
            raw.length == 3 && raw[1] == '十' -> digits[raw[0]]?.times(10)?.plus(digits[raw[2]] ?: 0)
            raw.length == 1 -> digits[raw[0]]
            else -> null
        }
    }
}
