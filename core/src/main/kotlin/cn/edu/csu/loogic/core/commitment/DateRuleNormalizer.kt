package cn.edu.csu.loogic.core.commitment

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * P1：**只解析日期**的规则解析器。
 *
 * 它能做：绝对日期（`2026年11月23日`、`2026-11-23`）、相对日（今天/明天/后天）。
 * 它不做：时刻、时段、截止（分别属于 P2/P3），也不推断缺少年份的日期、不猜"周五"是哪天。
 *
 * 输出形状固定为 **DAY 粒度的整天窗口** `[当天 00:00, 次日 00:00)`：
 * "明天开会"只说明是明天，不臆测几点 —— 时刻属于 P2。
 *
 * 相对日一律以 `receivedAtMillis` 换到调用方时区后的**那一天**为基准，绝不读系统当前时间。
 *
 * P2 起，带时刻的文本请使用 [DateTimeRuleNormalizer]；本类保留为"只处理日期"的实现。
 */
class DateRuleNormalizer : TimeNormalizer {

    override fun parse(text: String, receivedAtMillis: Long, zoneId: String): TimeParseResult {
        val zone = NormalizerInput.requireValid(text, receivedAtMillis, zoneId)
        val normalized = TextNormalization.normalize(text)
        val baseDate = Instant.ofEpochMilli(receivedAtMillis).atZone(zone).toLocalDate()

        val scans = DateRules.scan(normalized, baseDate)
        val first = scans.firstOrNull()
            ?: return unresolved(
                raw = text,
                baseMillis = receivedAtMillis,
                zoneId = zoneId,
                reason = DateRules.reasonForUnresolved(normalized),
            )

        return when (first) {
            is DateRules.Scan.Invalid -> unresolved(
                raw = originalSlice(first, text),
                baseMillis = receivedAtMillis,
                zoneId = zoneId,
                reason = ParseReason.INVALID_INPUT,
            )

            is DateRules.Scan.MissingYear -> unresolved(
                raw = originalSlice(first, text),
                baseMillis = receivedAtMillis,
                zoneId = zoneId,
                reason = ParseReason.MISSING_YEAR,
            )

            is DateRules.Scan.Ambiguous -> unresolved(
                raw = originalSlice(first, text),
                baseMillis = receivedAtMillis,
                zoneId = zoneId,
                reason = first.reason,
            )

            is DateRules.Scan.Valid -> resolve(
                hit = first,
                scanCount = scans.size,
                originalText = text,
                baseMillis = receivedAtMillis,
                zoneId = zoneId,
                zone = zone,
            )
        }
    }

    private fun resolve(
        hit: DateRules.Scan.Valid,
        scanCount: Int,
        originalText: String,
        baseMillis: Long,
        zoneId: String,
        zone: ZoneId,
    ): TimeParseResult {
        // 用显式的次日 00:00 作为结束，而不是 +24h ——
        // 夏令时切换日只有 23 或 25 小时，+24h 会把窗口边界算错。
        val start = endpoint(CalendarMath.startOfDay(hit.date, zone)) ?: return unresolved(
            raw = originalSlice(hit, originalText),
            baseMillis = baseMillis,
            zoneId = zoneId,
            reason = ParseReason.DST_GAP,
        )
        val end = endpoint(CalendarMath.startOfDay(hit.date.plusDays(1), zone)) ?: return unresolved(
            raw = originalSlice(hit, originalText),
            baseMillis = baseMillis,
            zoneId = zoneId,
            reason = ParseReason.DST_GAP,
        )

        val multiple = scanCount > 1
        // 多个表达式时保留完整原文，避免用户只看到被截取的第一段
        val raw = if (multiple) originalText else originalSlice(hit, originalText)

        val expr = TimeExpr.window(
            raw = raw,
            baseMillis = baseMillis,
            startMillis = start.millis,
            endMillis = end.millis,
            precision = TimePrecision.DAY,
            parseZoneId = zoneId,
        )

        val alternative = if (start.alternative != null || end.alternative != null) {
            TimeExpr.window(
                raw = raw,
                baseMillis = baseMillis,
                startMillis = start.alternative ?: start.millis,
                endMillis = end.alternative ?: end.millis,
                precision = TimePrecision.DAY,
                parseZoneId = zoneId,
            )
        } else {
            null
        }

        val alternatives = listOfNotNull(alternative)
        val needsConfirm = multiple || alternatives.isNotEmpty()
        return TimeParseResult(
            expr = expr,
            needsConfirmation = needsConfirm,
            confidence = if (needsConfirm) 0.6f else CONFIDENCE_SINGLE_DATE,
            reason = when {
                alternatives.isNotEmpty() -> ParseReason.DST_OVERLAP
                multiple -> ParseReason.MULTIPLE_EXPRESSIONS
                else -> null
            },
            alternatives = alternatives,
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
        expr = TimeExpr.vague(raw = raw, baseMillis = baseMillis, parseZoneId = zoneId),
        needsConfirmation = true,
        confidence = 0f,
        reason = reason,
    )

    /** 归一化是一一对应的字符替换，因此下标可直接用于原文。 */
    private fun originalSlice(scan: DateRules.Scan, originalText: String): String {
        val end = (scan.index + scan.raw.length).coerceAtMost(originalText.length)
        return if (scan.index in 0 until end) originalText.substring(scan.index, end) else originalText
    }

    private fun InstantResolution.millisOrNull(): Long? = when (this) {
        is InstantResolution.Exact -> millis
        is InstantResolution.Overlap -> earlierMillis
        InstantResolution.Gap -> null
    }

    private companion object {
        const val CONFIDENCE_SINGLE_DATE = 0.9f
    }
}
