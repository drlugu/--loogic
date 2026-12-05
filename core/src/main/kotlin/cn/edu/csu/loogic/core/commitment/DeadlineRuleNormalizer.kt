package cn.edu.csu.loogic.core.commitment

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * P3：**截止时间**解析。
 *
 * 与 P2 的区别是业务语义，不是时间边界：
 * - "周五开会" → 日程占用（P2，`isDeadline = false`）
 * - "周五交报告 / 周五前完成" → 截止（P3，`isDeadline = true`，**不占用整段时间**）
 *
 * 支持（按冻结口径）：
 *
 * | 表达 | 结果 |
 * |---|---|
 * | `周五前完成` | 截止窗口 `[消息时间, 周六 00:00)`，含周五整天 |
 * | `周五当天完成` | 周五整天窗口（**非截止**，与 P1 一致） |
 * | `月底前完成` | 截止窗口 `[消息时间, 下月 1 日 00:00)` |
 * | `三天内完成` | 截止窗口 `[消息时间, 消息时间 + 72h)` |
 * | `本周内完成` | 截止窗口 `[消息时间, 下周一 00:00)` |
 * | `明天9点前提交` | 截止点 `[明天 09:00]`（INSTANT） |
 * | `9点前` | 缺日期 → `MISSING_DATE` |
 * | `尽快完成` | 无边界 → `UNBOUNDED` |
 *
 * 不做：可行性检查、自动顺延、自动选替代日期、改 M3 规则。
 */
class DeadlineRuleNormalizer : TimeNormalizer {

    override fun parse(text: String, receivedAtMillis: Long, zoneId: String): TimeParseResult {
        val zone = NormalizerInput.requireValid(text, receivedAtMillis, zoneId)
        val normalized = TextNormalization.normalize(text)
        val baseDate = Instant.ofEpochMilli(receivedAtMillis).atZone(zone).toLocalDate()

        timeDeadline(normalized, text, baseDate, receivedAtMillis, zoneId, zone)?.let { return it }
        daysWithinDeadline(normalized, text, receivedAtMillis, zoneId)?.let { return it }
        weekWithinDeadline(normalized, text, baseDate, receivedAtMillis, zoneId, zone)?.let { return it }
        monthEndDeadline(normalized, text, baseDate, receivedAtMillis, zoneId, zone)?.let { return it }
        dateDeadline(normalized, text, baseDate, receivedAtMillis, zoneId, zone)?.let { return it }
        sameDayWindow(normalized, text, baseDate, receivedAtMillis, zoneId, zone)?.let { return it }

        // 文本提到"尽快"这类无边界表达
        if (normalized.contains("尽快") || normalized.contains("有空")) {
            return unresolved(text, receivedAtMillis, zoneId, ParseReason.UNBOUNDED)
        }

        // 不是截止表达，交回给后续解析器（P2）
        return unresolved(text, receivedAtMillis, zoneId, ParseReason.UNSUPPORTED_FORMAT)
    }

    // ---- 时间级截止：<date><time>前 ----

    private fun timeDeadline(
        normalized: String,
        originalText: String,
        baseDate: LocalDate,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): TimeParseResult? {
        val scan = TimeRules.scan(normalized, allowBlockers = true)
        val hit = scan.hits.firstOrNull() as? TimeRules.ClockHit ?: return null
        val suffix = deadlineSuffix(normalized, hit.index + hit.raw.length) ?: return null

        return when (val date = resolveDate(normalized, baseDate)) {
            is DateResolution.Failed -> unresolved(
                raw = span(originalText, hit.index, suffix.end),
                baseMillis = baseMillis,
                zoneId = zoneId,
                reason = date.reason,
            )

            is DateResolution.Ok -> {
                val at = CalendarMath.atTime(date.date, hit.hour, hit.minute, zone)
                when (at) {
                    is InstantResolution.Gap -> unresolved(
                        raw = span(originalText, date.index, suffix.end),
                        baseMillis = baseMillis,
                        zoneId = zoneId,
                        reason = ParseReason.DST_GAP,
                    )

                    is InstantResolution.Exact -> {
                        val raw = span(originalText, minOf(date.index, hit.index), suffix.end)
                        single(
                            expr = TimeExpr.deadlineAt(raw, baseMillis, at.millis, zoneId),
                            baseMillis = baseMillis,
                        )
                    }

                    is InstantResolution.Overlap -> {
                        val raw = span(originalText, minOf(date.index, hit.index), suffix.end)
                        single(
                            expr = TimeExpr.deadlineAt(raw, baseMillis, at.earlierMillis, zoneId),
                            baseMillis = baseMillis,
                            alternative = TimeExpr.deadlineAt(raw, baseMillis, at.laterMillis, zoneId),
                        )
                    }
                }
            }
        }
    }

    // ---- N 天内 ----

    private fun daysWithinDeadline(
        normalized: String,
        originalText: String,
        baseMillis: Long,
        zoneId: String,
    ): TimeParseResult? {
        val match = daysWithin.find(normalized) ?: return null
        val days = parseCount(match.groupValues[1])
            ?: return unresolved(match.value, baseMillis, zoneId, ParseReason.INVALID_INPUT)
        if (days <= 0 || days > MAX_DAYS) {
            return unresolved(match.value, baseMillis, zoneId, ParseReason.INVALID_INPUT)
        }

        val endMillis = baseMillis + days * 24L * 60 * 60 * 1000
        val raw = span(originalText, match.range.first, match.range.last + 1)
        return single(
            expr = TimeExpr.deadlineWindow(raw, baseMillis, baseMillis, endMillis, zoneId),
            baseMillis = baseMillis,
        )
    }

    // ---- 本周内 ----

    private fun weekWithinDeadline(
        normalized: String,
        originalText: String,
        baseDate: LocalDate,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): TimeParseResult? {
        val match = weekWithin.find(normalized) ?: return null
        val boundaryDate = nextMonday(baseDate)
        val raw = span(originalText, match.range.first, match.range.last + 1)
        return windowDeadline(raw, baseMillis, boundaryDate, zoneId, zone)
    }

    // ---- 月底前 ----

    private fun monthEndDeadline(
        normalized: String,
        originalText: String,
        baseDate: LocalDate,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): TimeParseResult? {
        val marker = monthEnd.find(normalized) ?: return null
        // 必须有截止后缀，否则"月底"本身只是日期表达
        val suffix = deadlineSuffix(normalized, marker.range.last + 1) ?: return null

        val boundaryDate = baseDate.withDayOfMonth(1).plusMonths(1)
        val raw = span(originalText, marker.range.first, suffix.end)
        return windowDeadline(raw, baseMillis, boundaryDate, zoneId, zone)
    }

    // ---- <date>前 ----

    private fun dateDeadline(
        normalized: String,
        originalText: String,
        baseDate: LocalDate,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): TimeParseResult? {
        return when (val date = resolveDate(normalized, baseDate)) {
            is DateResolution.Ok -> {
                val suffix = deadlineSuffix(normalized, date.index + date.length) ?: return null
                val raw = span(originalText, date.index, suffix.end)
                windowDeadline(raw, baseMillis, date.date.plusDays(1), zoneId, zone)
            }

            is DateResolution.Failed -> {
                // 有截止后缀、但日期本身解析不成（缺年份 / 无效 / 周几含糊）时，由 P3 报明确原因
                if (deadlineSuffixAnywhere(normalized) == null) return null
                unresolved(originalText, baseMillis, zoneId, date.reason)
            }
        }
    }

    // ---- <date>当天（非截止整天窗口）----

    private fun sameDayWindow(
        normalized: String,
        originalText: String,
        baseDate: LocalDate,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): TimeParseResult? {
        val marker = sameDay.find(normalized) ?: return null
        val date = resolveDate(normalized, baseDate)
        val resolved = when (date) {
            is DateResolution.Ok -> date
            is DateResolution.Failed -> return unresolved(
                raw = span(originalText, marker.range.first, marker.range.last + 1),
                baseMillis = baseMillis,
                zoneId = zoneId,
                reason = date.reason,
            )
        }

        val start = endpoint(CalendarMath.startOfDay(resolved.date, zone)) ?: return unresolved(
            raw = span(originalText, resolved.index, marker.range.last + 1),
            baseMillis = baseMillis,
            zoneId = zoneId,
            reason = ParseReason.DST_GAP,
        )
        val end = endpoint(CalendarMath.startOfDay(resolved.date.plusDays(1), zone)) ?: return unresolved(
            raw = span(originalText, resolved.index, marker.range.last + 1),
            baseMillis = baseMillis,
            zoneId = zoneId,
            reason = ParseReason.DST_GAP,
        )

        val raw = span(originalText, resolved.index, marker.range.last + 1)
        val expr = TimeExpr.window(
            raw = raw,
            baseMillis = baseMillis,
            startMillis = start.millis,
            endMillis = end.millis,
            precision = TimePrecision.DAY,
            parseZoneId = zoneId,
        )
        return if (start.alternative == null && end.alternative == null) {
            single(expr, baseMillis)
        } else {
            single(
                expr = expr,
                baseMillis = baseMillis,
                alternative = TimeExpr.window(
                    raw = raw,
                    baseMillis = baseMillis,
                    startMillis = start.alternative ?: start.millis,
                    endMillis = end.alternative ?: end.millis,
                    precision = TimePrecision.DAY,
                    parseZoneId = zoneId,
                ),
            )
        }
    }

    // ---- 共用构件 ----

    private data class Suffix(val start: Int, val end: Int)

    private val deadlineSuffixPattern = Regex("""^\s*(?:之前|以前|前)""")

    private fun deadlineSuffix(normalized: String, from: Int): Suffix? {
        if (from > normalized.length) return null
        val match = deadlineSuffixPattern.find(normalized.substring(from)) ?: return null
        return Suffix(start = from + match.range.first, end = from + match.range.last + 1)
    }

    /** 找不到具体日期时，退而找文本里任意位置的截止后缀（用于报 MISSING_DATE / MISSING_YEAR）。 */
    private fun deadlineSuffixAnywhere(normalized: String): Suffix? {
        val match = Regex("""(?:之前|以前|前)""").find(normalized) ?: return null
        return Suffix(start = match.range.first, end = match.range.last + 1)
    }

    private fun windowDeadline(
        raw: String,
        baseMillis: Long,
        boundaryDate: LocalDate,
        zoneId: String,
        zone: ZoneId,
    ): TimeParseResult {
        val end = endpoint(CalendarMath.startOfDay(boundaryDate, zone))
            ?: return unresolved(raw, baseMillis, zoneId, ParseReason.DST_GAP)

        if (end.millis <= baseMillis) {
            return unresolved(raw, baseMillis, zoneId, ParseReason.INVALID_INPUT)
        }

        val expr = TimeExpr.deadlineWindow(raw, baseMillis, baseMillis, end.millis, zoneId)
        return if (end.alternative == null) {
            single(expr, baseMillis)
        } else {
            single(
                expr = expr,
                baseMillis = baseMillis,
                alternative = TimeExpr.deadlineWindow(
                    raw,
                    baseMillis,
                    baseMillis,
                    end.alternative,
                    zoneId,
                ),
            )
        }
    }

    private sealed interface DateResolution {
        data class Ok(val date: LocalDate, val index: Int, val length: Int) : DateResolution
        data class Failed(val reason: ParseReason) : DateResolution
    }

    private fun resolveDate(normalized: String, baseDate: LocalDate): DateResolution {
        val scans = DateRules.scan(normalized, baseDate)
        when (val first = scans.firstOrNull()) {
            is DateRules.Scan.Valid -> return DateResolution.Ok(first.date, first.index, first.raw.length)
            is DateRules.Scan.MissingYear -> return DateResolution.Failed(ParseReason.MISSING_YEAR)
            is DateRules.Scan.Invalid -> return DateResolution.Failed(ParseReason.INVALID_INPUT)
            is DateRules.Scan.Ambiguous -> return DateResolution.Failed(first.reason)
            null -> Unit
        }

        val weekdayMatch = weekday.find(normalized)
        if (weekdayMatch != null) {
            val prefix = weekdayMatch.groupValues[1]
            val dayOfWeek = dayOfWeekOf(weekdayMatch.groupValues[2])
            val monday = baseDate.minusDays((baseDate.dayOfWeek.value - 1).toLong())
            var date = monday.plusDays((dayOfWeek - 1).toLong())
            if (prefix == "下周") date = date.plusWeeks(1)

            // 已经过去且没写"下周"：不猜是本周还是下周
            if (prefix != "下周" && date < baseDate) {
                return DateResolution.Failed(ParseReason.AMBIGUOUS_WEEK)
            }
            return DateResolution.Ok(date, weekdayMatch.range.first, weekdayMatch.value.length)
        }

        return DateResolution.Failed(
            if (DateRules.hasWeekExpression(normalized)) {
                DateRules.reasonForUnresolved(normalized)
            } else {
                ParseReason.MISSING_DATE
            },
        )
    }

    private fun dayOfWeekOf(char: String): Int = when (char) {
        "一" -> 1
        "二" -> 2
        "三" -> 3
        "四" -> 4
        "五" -> 5
        "六" -> 6
        "日", "天" -> 7
        else -> 7
    }

    private fun nextMonday(baseDate: LocalDate): LocalDate =
        baseDate.plusDays((8 - baseDate.dayOfWeek.value).toLong())

    private fun unresolved(
        raw: String,
        baseMillis: Long,
        zoneId: String,
        reason: ParseReason,
    ): TimeParseResult = TimeParseResult(
        expr = TimeExpr.vague(raw.ifBlank { "（空）" }, baseMillis, zoneId),
        needsConfirmation = true,
        confidence = 0f,
        reason = reason,
    )

    private fun single(
        expr: TimeExpr,
        baseMillis: Long,
        alternative: TimeExpr? = null,
    ): TimeParseResult {
        val alternatives = listOfNotNull(alternative)
        return TimeParseResult(
            expr = expr,
            needsConfirmation = alternatives.isNotEmpty(),
            confidence = if (alternatives.isEmpty()) CONFIDENCE else 0.6f,
            reason = if (alternatives.isEmpty()) null else ParseReason.DST_OVERLAP,
            alternatives = alternatives,
        )
    }

    private data class Endpoint(val millis: Long, val alternative: Long?)

    private fun endpoint(resolution: InstantResolution): Endpoint? = when (resolution) {
        is InstantResolution.Gap -> null
        is InstantResolution.Exact -> Endpoint(resolution.millis, null)
        is InstantResolution.Overlap -> Endpoint(resolution.earlierMillis, resolution.laterMillis)
    }

    private fun span(originalText: String, start: Int, end: Int): String {
        val s = start.coerceIn(0, originalText.length)
        val e = end.coerceIn(s, originalText.length)
        return originalText.substring(s, e)
    }

    private fun parseCount(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        val digits = mapOf(
            '一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5,
            '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        return when {
            raw == "十" -> 10
            raw.length == 2 && raw[0] == '十' -> digits[raw[1]]?.plus(10)
            raw.length == 2 && raw[1] == '十' -> digits[raw[0]]?.times(10)
            raw.length == 1 -> digits[raw[0]]
            else -> null
        }
    }

    private companion object {
        const val CONFIDENCE = 0.85f
        const val MAX_DAYS = 90

        val daysWithin = Regex("""(\d{1,2}|[一二三四五六七八九十]{1,2})\s*天内""")
        val weekWithin = Regex("""(?:本周|这周|本星期|这个星期)\s*内""")
        val monthEnd = Regex("""月底|月末""")
        val sameDay = Regex("""当天""")
        val weekday = Regex("""(本周|这周|下周)?(?:周|星期)([一二三四五六日天])""")
    }
}
