package cn.edu.csu.loogic.core.commitment

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * P2：日期 + 时刻的组合解析器。
 *
 * 分工：
 * - 没有任何时刻表达 → 完全交给 P1 的 [DateRuleNormalizer]（保持日期语义不变）；
 * - 有时刻、没有日期 → `MISSING_DATE`，不补日期；
 * - 有时刻、日期缺年份/无效 → 先报日期问题（`MISSING_YEAR` / `INVALID_INPUT`）；
 * - 两者都有 → 合成 `TimeExpr`。
 *
 * 形状规则（严格遵守冻结契约）：
 * | 表达 | 精度 | 形状 |
 * |---|---|---|
 * | `09:30`（带分钟） | INSTANT | 点 |
 * | `9 点`（整点） | HOUR | `[09:00, 10:00)` |
 * | `9 点到 11 点` | HOUR | `[09:00, 11:00)` |
 * | 跨零点（如 23 点到 1 点） | RANGE | 次日结束 |
 * | `明天下午`（只有时段） | HALF_DAY | 时段窗口，不落成具体时刻 |
 *
 * 绝不把"下午"这种时段压成一个具体时刻；也绝不把时间段缩成一个时刻。
 */
class DateTimeRuleNormalizer(
    private val dateOnly: TimeNormalizer = DateRuleNormalizer(),
) : TimeNormalizer {

    override fun parse(text: String, receivedAtMillis: Long, zoneId: String): TimeParseResult {
        val zone = NormalizerInput.requireValid(text, receivedAtMillis, zoneId)
        val normalized = TextNormalization.normalize(text)
        val timeScan = TimeRules.scan(normalized)

        // 数值上不成立的时间先进无效输入；语义上说不清的（三点半、9 点以后）再走不支持
        if (timeScan.invalid) {
            return unresolved(text, receivedAtMillis, zoneId, ParseReason.INVALID_INPUT)
        }
        if (timeScan.unsupported) {
            return unresolved(text, receivedAtMillis, zoneId, ParseReason.UNSUPPORTED_FORMAT)
        }
        if (timeScan.hits.isEmpty()) {
            return dateOnly.parse(text, receivedAtMillis, zoneId)
        }

        val baseDate = Instant.ofEpochMilli(receivedAtMillis).atZone(zone).toLocalDate()
        val dateScans = DateRules.scan(normalized, baseDate)

        when (val firstDate = dateScans.firstOrNull()) {
            is DateRules.Scan.Invalid -> return unresolved(
                raw = originalSlice(firstDate, text),
                baseMillis = receivedAtMillis,
                zoneId = zoneId,
                reason = ParseReason.INVALID_INPUT,
            )

            is DateRules.Scan.MissingYear -> return unresolved(
                raw = originalSlice(firstDate, text),
                baseMillis = receivedAtMillis,
                zoneId = zoneId,
                reason = ParseReason.MISSING_YEAR,
            )

            is DateRules.Scan.Ambiguous -> return unresolved(
                raw = originalSlice(firstDate, text),
                baseMillis = receivedAtMillis,
                zoneId = zoneId,
                reason = firstDate.reason,
            )

            null -> {
                val reason = if (DateRules.hasWeekExpression(normalized)) {
                    DateRules.reasonForUnresolved(normalized)
                } else {
                    ParseReason.MISSING_DATE
                }
                return unresolved(text, receivedAtMillis, zoneId, reason)
            }

            is DateRules.Scan.Valid -> Unit
        }

        val date = (dateScans.first() as DateRules.Scan.Valid).date
        val dateScan = dateScans.first() as DateRules.Scan.Valid
        val timeHit = timeScan.hits.first()
        val multiple = dateScans.size > 1 || timeScan.hits.size > 1

        return build(
            date = date,
            dateIndex = dateScan.index,
            dateLength = dateScan.raw.length,
            hit = timeHit,
            multiple = multiple,
            originalText = text,
            baseMillis = receivedAtMillis,
            zoneId = zoneId,
            zone = zone,
        )
    }

    private fun build(
        date: LocalDate,
        dateIndex: Int,
        dateLength: Int,
        hit: TimeRules.TimeHit,
        multiple: Boolean,
        originalText: String,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): TimeParseResult {
        // 日期与时刻合成一个时间表达（"明天9点"整段保留），多个表达式时保留完整原文
        val raw = if (multiple) {
            originalText
        } else {
            val start = minOf(dateIndex, hit.index)
            val end = maxOf(dateIndex + dateLength, hit.index + hit.raw.length).coerceAtMost(originalText.length)
            if (start in 0..<end) originalText.substring(start, end) else originalText
        }

        // 起止相同既可能是 0 秒也可能是 24 小时，说不清 → 无效输入，而不是夏令时缺口
        if (hit is TimeRules.RangeHit &&
            hit.startHour * 60 + hit.startMinute == hit.endHour * 60 + hit.endMinute
        ) {
            return unresolved(raw, baseMillis, zoneId, ParseReason.INVALID_INPUT)
        }
        val built = when (hit) {
            is TimeRules.ClockHit -> clock(date, hit, raw, baseMillis, zoneId, zone)
            is TimeRules.RangeHit -> range(date, hit, raw, baseMillis, zoneId, zone)
            is TimeRules.PeriodHit -> period(date, hit, raw, baseMillis, zoneId, zone)
        } ?: return unresolved(raw, baseMillis, zoneId, ParseReason.DST_GAP)

        val alternatives = listOfNotNull(built.alternative)
        val needsConfirm = multiple || alternatives.isNotEmpty()
        val reason = when {
            alternatives.isNotEmpty() -> ParseReason.DST_OVERLAP
            multiple -> ParseReason.MULTIPLE_EXPRESSIONS
            else -> null
        }

        return TimeParseResult(
            expr = built.expr,
            needsConfirmation = needsConfirm,
            confidence = if (needsConfirm) 0.6f else CONFIDENCE,
            reason = reason,
            alternatives = alternatives,
        )
    }

    private fun clock(
        date: LocalDate,
        hit: TimeRules.ClockHit,
        raw: String,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): Built? {
        if (hit.hasMinute) {
            val at = endpoint(CalendarMath.atTime(date, hit.hour, hit.minute, zone)) ?: return null
            return Built(
                expr = TimeExpr.instant(raw, baseMillis, at.millis, zoneId),
                alternative = at.alternative?.let { TimeExpr.instant(raw, baseMillis, it, zoneId) },
            )
        }

        // 整点 → [h:00, h+1:00)，23 点的结束落在次日 00:00
        val startDate = date
        val endDate = if (hit.hour == 23) date.plusDays(1) else date
        val endHour = (hit.hour + 1) % 24

        val start = endpoint(CalendarMath.atTime(startDate, hit.hour, 0, zone)) ?: return null
        val end = endpoint(CalendarMath.atTime(endDate, endHour, 0, zone)) ?: return null

        return Built(
            expr = TimeExpr.window(
                raw = raw,
                baseMillis = baseMillis,
                startMillis = start.millis,
                endMillis = end.millis,
                precision = TimePrecision.HOUR,
                parseZoneId = zoneId,
            ),
            alternative = buildAlternative(start, end, raw, baseMillis, zoneId, TimePrecision.HOUR),
        )
    }

    private fun range(
        date: LocalDate,
        hit: TimeRules.RangeHit,
        raw: String,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): Built? {
        val startMinutes = hit.startHour * 60 + hit.startMinute
        val endMinutes = hit.endHour * 60 + hit.endMinute

        // 起止相同 → 既可能是 0 也可能是 24 小时，说不清，交给调用方判无效
        if (startMinutes == endMinutes) return null

        val crossMidnight = endMinutes < startMinutes
        val endDate = if (crossMidnight) date.plusDays(1) else date

        val start = endpoint(CalendarMath.atTime(date, hit.startHour, hit.startMinute, zone)) ?: return null
        val end = endpoint(CalendarMath.atTime(endDate, hit.endHour, hit.endMinute, zone)) ?: return null
        val precision = if (crossMidnight) TimePrecision.RANGE else TimePrecision.HOUR

        return Built(
            expr = TimeExpr.window(
                raw = raw,
                baseMillis = baseMillis,
                startMillis = start.millis,
                endMillis = end.millis,
                precision = precision,
                parseZoneId = zoneId,
            ),
            alternative = buildAlternative(start, end, raw, baseMillis, zoneId, precision),
        )
    }

    private fun period(
        date: LocalDate,
        hit: TimeRules.PeriodHit,
        raw: String,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): Built? {
        val start = endpoint(
            CalendarMath.atTime(date, hit.period.startMinutes / 60, hit.period.startMinutes % 60, zone),
        ) ?: return null
        val end = endpoint(
            CalendarMath.atTime(date, hit.period.endMinutes / 60, hit.period.endMinutes % 60, zone),
        ) ?: return null

        return Built(
            expr = TimeExpr.window(
                raw = raw,
                baseMillis = baseMillis,
                startMillis = start.millis,
                endMillis = end.millis,
                precision = TimePrecision.HALF_DAY,
                parseZoneId = zoneId,
            ),
            alternative = buildAlternative(start, end, raw, baseMillis, zoneId, TimePrecision.HALF_DAY),
        )
    }

    /**
     * 夏令时回拨导致端点有两个绝对时刻时，用较晚的那一个构造候选结果，
     * 让用户能真正二选一，而不是只看到一个已被程序选定的时间。
     */
    private fun buildAlternative(
        start: Endpoint,
        end: Endpoint,
        raw: String,
        baseMillis: Long,
        zoneId: String,
        precision: TimePrecision,
    ): TimeExpr? {
        if (start.alternative == null && end.alternative == null) return null
        return TimeExpr.window(
            raw = raw,
            baseMillis = baseMillis,
            startMillis = start.alternative ?: start.millis,
            endMillis = end.alternative ?: end.millis,
            precision = precision,
            parseZoneId = zoneId,
        )
    }

    private data class Endpoint(val millis: Long, val alternative: Long?)

    private fun endpoint(resolution: InstantResolution): Endpoint? = when (resolution) {
        is InstantResolution.Gap -> null
        is InstantResolution.Exact -> Endpoint(resolution.millis, null)
        is InstantResolution.Overlap -> Endpoint(resolution.earlierMillis, resolution.laterMillis)
    }

    private fun unresolved(
        raw: String,
        baseMillis: Long,
        zoneId: String,
        reason: ParseReason,
    ): TimeParseResult = TimeParseResult(
        expr = TimeExpr.vague(raw = raw.ifBlank { INVALID_PLACEHOLDER }, baseMillis = baseMillis, parseZoneId = zoneId),
        needsConfirmation = true,
        confidence = 0f,
        reason = reason,
    )

    private fun originalSlice(hit: TimeRules.TimeHit, originalText: String): String =
        sliceByIndex(originalText, hit.index, hit.raw.length)

    private fun originalSlice(scan: DateRules.Scan, originalText: String): String =
        sliceByIndex(originalText, scan.index, scan.raw.length)

    /** 归一化是一一对应的字符替换，因此下标可直接用于原文。 */
    private fun sliceByIndex(originalText: String, index: Int, length: Int): String {
        val end = (index + length).coerceAtMost(originalText.length)
        return if (index in 0 until end) originalText.substring(index, end) else originalText
    }

    private data class Built(val expr: TimeExpr, val alternative: TimeExpr?)

    private companion object {
        const val CONFIDENCE = 0.85f
        const val INVALID_PLACEHOLDER = "（空）"
    }
}
