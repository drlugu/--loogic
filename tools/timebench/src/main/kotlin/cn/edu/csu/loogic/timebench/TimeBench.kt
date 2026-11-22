package cn.edu.csu.loogic.timebench

import cn.edu.csu.loogic.core.commitment.TimeNormalizer
import cn.edu.csu.loogic.core.commitment.TimePrecision
import cn.edu.csu.loogic.eval.TimeMatch
import cn.edu.csu.loogic.eval.TimeRange
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 单条样例的评测明细（同时用于报告里的可追溯记录）。 */
data class CaseResult(
    val case: TimeCase,
    val statusOk: Boolean,
    val reasonOk: Boolean,
    val precisionOk: Boolean,
    val deadlineOk: Boolean,
    val windowOk: Boolean,
    val confirmOk: Boolean,
    val tzOk: Boolean,
    val alternativesOk: Boolean,
    val dateOk: Boolean,
    val clockOk: Boolean,
    val windowScore: Double,
    /** 生成了本不该存在的具体时间，或具体时间与期望不符。 */
    val fabricated: Boolean,
    val actualPrecision: String,
    val actualDeadline: Boolean,
    val actualConfirm: Boolean,
    val actualReason: String?,
    val actualStart: String?,
    val actualEnd: String?,
    val actualAlternatives: Int,
) {
    val passed: Boolean
        get() = statusOk && reasonOk && precisionOk && deadlineOk && windowOk &&
            confirmOk && tzOk && alternativesOk && !fabricated
}

/** 汇总指标。所有比率的分母都在报告里写明，避免用不同口径互相比较。 */
data class BenchReport(
    val results: List<CaseResult>,
    val total: Int,
    val statusCorrect: Int,
    val reasonCorrect: Int,
    val deadlineCorrect: Int,
    val tzCorrect: Int,
    val confirmCorrect: Int,
    val dateCorrect: Int,
    val dateTotal: Int,
    val clockCorrect: Int,
    val clockTotal: Int,
    val windowCorrect: Int,
    val windowTotal: Int,
    val dstCorrect: Int,
    val dstTotal: Int,
    val fabricated: Int,
    val averageWindowScore: Double,
) {
    val failures: List<CaseResult> get() = results.filter { !it.passed }
    val passed: Int get() = results.count { it.passed }
}

object TimeBench {

    fun evaluate(cases: List<TimeCase>, normalizer: TimeNormalizer): BenchReport {
        val results = cases.map { evaluateCase(it, normalizer) }

        val dstCases = results.filter { it.case.expect.reason?.startsWith("DST_") == true }
        val windowCases = results.filter { hasWindowExpectation(it.case) }
        val clockCases = windowCases.filter {
            it.case.expect.precision == TimePrecision.INSTANT.name ||
                it.case.expect.precision == TimePrecision.HOUR.name
        }
        val scored = results.filter { it.windowScore > 0.0 }

        return BenchReport(
            results = results,
            total = results.size,
            statusCorrect = results.count { it.statusOk },
            reasonCorrect = results.count { it.reasonOk },
            deadlineCorrect = results.count { it.deadlineOk },
            tzCorrect = results.count { it.tzOk },
            confirmCorrect = results.count { it.confirmOk },
            dateCorrect = windowCases.count { it.dateOk },
            dateTotal = windowCases.size,
            clockCorrect = clockCases.count { it.clockOk },
            clockTotal = clockCases.size,
            windowCorrect = windowCases.count { it.windowOk },
            windowTotal = windowCases.size,
            dstCorrect = dstCases.count { it.reasonOk && it.alternativesOk },
            dstTotal = dstCases.size,
            fabricated = results.count { it.fabricated },
            averageWindowScore = if (scored.isEmpty()) 0.0 else scored.sumOf { it.windowScore } / scored.size,
        )
    }

    private fun hasWindowExpectation(case: TimeCase): Boolean =
        case.expect.status == "RESOLVED" && case.expect.start != null && case.expect.end != null

    private fun evaluateCase(case: TimeCase, normalizer: TimeNormalizer): CaseResult {
        val result = normalizer.parse(case.text, case.receivedAtMillis, case.zoneId)
        val expect = case.expect
        val zone = ZoneId.of(case.zoneId)

        val actualStatus = if (result.expr.precision == TimePrecision.VAGUE) "VAGUE" else "RESOLVED"
        val statusOk = actualStatus == expect.status
        val reasonOk = (expect.reason == null && result.reason == null) ||
            expect.reason == result.reason?.name
        val precisionOk = if (expect.status == "RESOLVED") {
            result.expr.precision.name == expect.precision
        } else {
            true
        }
        val deadlineOk = result.expr.isDeadline == expect.deadline
        val tzOk = result.expr.parseZoneId == case.zoneId
        val confirmOk = result.needsConfirmation == expect.confirm
        val alternativesOk = result.alternatives.size == expect.alternatives

        val expectedStart = parseLocal(expect.start, zone)
        val expectedEnd = parseLocal(expect.end, zone)
        val expectsWindow = expect.status == "RESOLVED" && expectedStart != null && expectedEnd != null

        // 该有窗口时必须完全一致；不该有窗口时必须真的没有（否则就是伪造了具体时间）
        val windowOk = if (expectsWindow) {
            result.expr.startMillis == expectedStart && result.expr.endMillis == expectedEnd
        } else {
            result.expr.startMillis == null && result.expr.endMillis == null
        }

        val windowScore = if (expectsWindow && result.expr.startMillis != null && result.expr.endMillis != null) {
            TimeMatch.score(
                TimeRange(expectedStart!!, expectedEnd!!),
                TimeRange(result.expr.startMillis!!, result.expr.endMillis!!),
            )
        } else {
            0.0
        }

        val expectedDate = expectedStart?.let { LocalDate.ofInstant(java.time.Instant.ofEpochMilli(it), zone) }
        val actualDate = result.expr.startMillis?.let {
            LocalDate.ofInstant(java.time.Instant.ofEpochMilli(it), zone)
        }
        val dateOk = !expectsWindow || (expectedDate != null && expectedDate == actualDate)

        val clockOk = when {
            !expectsWindow -> true
            expect.precision != TimePrecision.INSTANT.name && expect.precision != TimePrecision.HOUR.name -> true
            else -> {
                val expectedTime = expectedStart?.let {
                    LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone).toLocalTime()
                }
                val actualTime = result.expr.startMillis?.let {
                    LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone).toLocalTime()
                }
                expectedTime != null && expectedTime == actualTime
            }
        }

        // 错误解析：该模糊却给了具体时间，或给了错误的具体时间
        val fabricated = (expect.status == "VAGUE" && actualStatus == "RESOLVED") ||
            (expect.status == "RESOLVED" && actualStatus == "RESOLVED" && !windowOk)

        return CaseResult(
            case = case,
            statusOk = statusOk,
            reasonOk = reasonOk,
            precisionOk = precisionOk,
            deadlineOk = deadlineOk,
            windowOk = windowOk,
            confirmOk = confirmOk,
            tzOk = tzOk,
            alternativesOk = alternativesOk,
            dateOk = dateOk,
            clockOk = clockOk,
            windowScore = windowScore,
            fabricated = fabricated,
            actualPrecision = result.expr.precision.name,
            actualDeadline = result.expr.isDeadline,
            actualConfirm = result.needsConfirmation,
            actualReason = result.reason?.name,
            actualStart = formatLocal(result.expr.startMillis, zone),
            actualEnd = formatLocal(result.expr.endMillis, zone),
            actualAlternatives = result.alternatives.size,
        )
    }

    private fun parseLocal(text: String?, zone: ZoneId): Long? {
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return null
        return runCatching { LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
    }

    private fun formatLocal(millis: Long?, zone: ZoneId): String? =
        millis?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone).toString() }
}
