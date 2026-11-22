package cn.edu.csu.loogic.core.commitment

import java.time.LocalDate

/**
 * 日期表达式扫描（P1 只认日期，不认时刻）。
 *
 * 支持的写法（P1 授权范围）：
 * - `2026年11月23日` / `2026年11月23号`
 * - `2026-11-23` / `2026/11/23` / `2026.11.23`
 * - 今天 / 今日 / 明天 / 明日 / 后天（以消息接收日为准）
 *
 * 明确不认、但要给出**具体原因**的写法：
 * - `11月23日`：缺年份，不推断 → [Scan.MissingYear]
 * - `2026年13月45日`、`2026-02-30`：日期不存在，不静默修正 → [Scan.Invalid]
 *
 * 不认也不推断：`周五`、`下周五`（属于后续阶段）、`下周`、`周末`。
 */
internal object DateRules {

    /** 一次扫描的三种结果。 */
    sealed interface Scan {
        val index: Int
        val raw: String

        /** 解析出一个确定日期。 */
        data class Valid(override val index: Int, override val raw: String, val date: LocalDate) : Scan

        /** 写法像日期但日期不存在（13 月、2 月 30 日…）。 */
        data class Invalid(override val index: Int, override val raw: String) : Scan

        /** 有月日但缺少年份。 */
        data class MissingYear(override val index: Int, override val raw: String) : Scan
    }

    private val fullDate = Regex("""(\d{4})\s*年\s*(\d{1,2})\s*月\s*(\d{1,2})\s*[日号]""")
    private val isoDate = Regex("""(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""")
    private val monthDay = Regex("""(\d{1,2})\s*月\s*(\d{1,2})\s*[日号]""")
    private val relative = Regex("""今天|今日|明天|明日|后天""")

    private val weekday = Regex("""(?:(?:下|这|本|上)?(?:周|星期))[一二三四五六日天]""")
    private val weekSpan = Regex("""(?:下|这|本)?(?:周|星期)""")

    /** 相对日偏移，以消息接收日为准。 */
    private val relativeOffsets = mapOf(
        "今天" to 0L,
        "今日" to 0L,
        "明天" to 1L,
        "明日" to 1L,
        "后天" to 2L,
    )

    /**
     * 扫描文本，按出现位置排序返回。
     *
     * 去重规则：`2026年11月23日` 里也含 `11月23日`，后者会被前者的区间覆盖，
     * 因此只保留更早、更长的那一个 —— 否则一句话会被误判成"多个日期"。
     */
    fun scan(text: String, baseDate: LocalDate): List<Scan> {
        val occupied = mutableListOf<IntRange>()
        val scans = mutableListOf<Scan>()

        fun isFree(range: IntRange): Boolean = occupied.none { it.first <= range.first && range.last <= it.last }

        fullDate.findAll(text).forEach { match ->
            val year = match.groupValues[1].toInt()
            val month = match.groupValues[2].toInt()
            val day = match.groupValues[3].toInt()
            occupied += match.range
            scans += if (isValid(year, month, day)) {
                Scan.Valid(match.range.first, match.value, LocalDate.of(year, month, day))
            } else {
                Scan.Invalid(match.range.first, match.value)
            }
        }

        isoDate.findAll(text).forEach { match ->
            if (!isFree(match.range)) return@forEach
            val year = match.groupValues[1].toInt()
            val month = match.groupValues[2].toInt()
            val day = match.groupValues[3].toInt()
            occupied += match.range
            scans += if (isValid(year, month, day)) {
                Scan.Valid(match.range.first, match.value, LocalDate.of(year, month, day))
            } else {
                Scan.Invalid(match.range.first, match.value)
            }
        }

        monthDay.findAll(text).forEach { match ->
            if (!isFree(match.range)) return@forEach
            occupied += match.range
            scans += Scan.MissingYear(match.range.first, match.value)
        }

        relative.findAll(text).forEach { match ->
            val offset = relativeOffsets[match.value] ?: return@forEach
            scans += Scan.Valid(match.range.first, match.value, baseDate.plusDays(offset))
        }

        return scans.sortedBy { it.index }
    }

    /** 文本里出现了日期类词汇、但 P1 不解析时，给出具体原因。 */
    fun reasonForUnresolved(text: String): ParseReason = when {
        weekday.containsMatchIn(text) -> ParseReason.UNSUPPORTED_FORMAT
        text.contains("周末") -> ParseReason.AMBIGUOUS_SPAN
        weekSpan.containsMatchIn(text) -> ParseReason.AMBIGUOUS_WEEK
        else -> ParseReason.UNSUPPORTED_FORMAT
    }

    /** 文本里是否有"周X / 下周 / 周末"这类星期表达（用于区分 MISSING_DATE 与更具体的原因）。 */
    fun hasWeekExpression(text: String): Boolean =
        weekday.containsMatchIn(text) || weekSpan.containsMatchIn(text) || text.contains("周末")

    /** 用 LocalDate.of 判定，**不用**宽松解析器，避免 2 月 30 日被静默修正。 */
    private fun isValid(year: Int, month: Int, day: Int): Boolean =
        runCatching { LocalDate.of(year, month, day) }.isSuccess
}
