package cn.edu.csu.loogic.timebench

import cn.edu.csu.loogic.core.commitment.ParseReason
import cn.edu.csu.loogic.core.commitment.TimeExpr
import cn.edu.csu.loogic.core.commitment.TimeNormalizer
import cn.edu.csu.loogic.core.commitment.TimeParseResult
import cn.edu.csu.loogic.core.commitment.TimePrecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 评测逻辑自身的测试：口径错了，指标再好看也没意义。 */
class TimeBenchTest {

    private val base = 1_795_140_000_000L
    private val zone = "Asia/Shanghai"

    /** 按文本返回预置结果，避免测试依赖真实解析器。 */
    private class StubNormalizer(private val byText: Map<String, TimeParseResult>) : TimeNormalizer {
        override fun parse(text: String, receivedAtMillis: Long, zoneId: String): TimeParseResult =
            byText.getValue(text)
    }

    private fun resolved(
        text: String,
        startLocal: String,
        endLocal: String,
        precision: TimePrecision = TimePrecision.HOUR,
        deadline: Boolean = false,
        confirm: Boolean = false,
        alternatives: List<TimeExpr> = emptyList(),
        reason: ParseReason? = null,
    ): TimeParseResult {
        val start = java.time.LocalDateTime.parse(startLocal)
            .atZone(java.time.ZoneId.of(zone)).toInstant().toEpochMilli()
        val end = java.time.LocalDateTime.parse(endLocal)
            .atZone(java.time.ZoneId.of(zone)).toInstant().toEpochMilli()
        val expr = if (precision == TimePrecision.INSTANT) {
            TimeExpr.instant(text, base, start, zone)
        } else if (deadline) {
            TimeExpr.deadlineWindow(text, base, start, end, zone)
        } else {
            TimeExpr.window(text, base, start, end, precision, zone)
        }
        return TimeParseResult(expr, confirm, 0.9f, reason, alternatives)
    }

    private fun vague(text: String, reason: ParseReason = ParseReason.UNSUPPORTED_FORMAT) =
        TimeParseResult(TimeExpr.vague(text, base, zone), true, 0f, reason)

    private fun case(
        id: String,
        text: String,
        expect: Expect,
        zoneId: String = zone,
    ) = TimeCase(id, text, base, zoneId, expect)

    @Test
    fun `完全正确的样例通过`() {
        val normalizer = StubNormalizer(
            mapOf("明天9点" to resolved("明天9点", "2026-11-21T09:00", "2026-11-21T10:00")),
        )
        val cases = listOf(
            case("c1", "明天9点", Expect("RESOLVED", "HOUR", false, "2026-11-21T09:00", "2026-11-21T10:00")),
        )

        val report = TimeBench.evaluate(cases, normalizer)

        assertEquals(1, report.total)
        assertEquals(1, report.passed)
        assertTrue(report.failures.isEmpty())
        assertEquals(1.0, report.averageWindowScore, 0.0001)
    }

    @Test
    fun `窗口不符判为错误解析`() {
        val normalizer = StubNormalizer(
            mapOf("明天9点" to resolved("明天9点", "2026-11-21T09:00", "2026-11-21T10:00")),
        )
        val cases = listOf(
            case("c1", "明天9点", Expect("RESOLVED", "HOUR", false, "2026-11-21T11:00", "2026-11-21T12:00")),
        )

        val report = TimeBench.evaluate(cases, normalizer)

        assertEquals(1, report.fabricated)
        assertEquals(0, report.windowCorrect)
        assertEquals(1, report.failures.size)
    }

    @Test
    fun `该模糊却给出具体时间 记为错误解析`() {
        val normalizer = StubNormalizer(
            mapOf("11月23日" to resolved("11月23日", "2026-11-23T00:00", "2026-11-24T00:00", TimePrecision.DAY)),
        )
        val cases = listOf(case("c1", "11月23日", Expect("VAGUE", reason = "MISSING_YEAR", confirm = true)))

        val report = TimeBench.evaluate(cases, normalizer)

        assertEquals(1, report.fabricated)
        assertFalse(report.results.single().statusOk)
    }

    @Test
    fun `模糊结果按原因计入`() {
        val normalizer = StubNormalizer(mapOf("11月23日" to vague("11月23日", ParseReason.MISSING_YEAR)))
        val cases = listOf(case("c1", "11月23日", Expect("VAGUE", reason = "MISSING_YEAR", confirm = true)))

        val report = TimeBench.evaluate(cases, normalizer)

        assertTrue(report.results.single().passed)
        assertEquals(0, report.fabricated)
    }

    @Test
    fun `原因不符判为失败`() {
        val normalizer = StubNormalizer(mapOf("尽快完成" to vague("尽快完成", ParseReason.UNSUPPORTED_FORMAT)))
        val cases = listOf(case("c1", "尽快完成", Expect("VAGUE", reason = "UNBOUNDED", confirm = true)))

        val report = TimeBench.evaluate(cases, normalizer)

        assertFalse(report.results.single().passed)
        assertEquals(0, report.reasonCorrect)
    }

    @Test
    fun `截止识别错误单独计入`() {
        val normalizer = StubNormalizer(
            mapOf("周五前完成" to resolved("周五前完成", "2026-11-20T10:00", "2026-11-21T00:00", TimePrecision.RANGE, deadline = false)),
        )
        val cases = listOf(
            case("c1", "周五前完成", Expect("RESOLVED", "RANGE", true, "2026-11-20T10:00", "2026-11-21T00:00")),
        )

        val report = TimeBench.evaluate(cases, normalizer)

        assertEquals(0, report.deadlineCorrect)
        assertFalse(report.results.single().passed)
    }

    @Test
    fun `DST 样例同时校验原因与候选数量`() {
        val overlapMoment = "2026-11-01T01:30"
        val alternative = TimeExpr.instant("2026年11月1日 01:30", base, base + 3_600_000L, "America/New_York")
        val normalizer = StubNormalizer(
            mapOf(
                "dst" to TimeParseResult(
                    expr = TimeExpr.instant("2026年11月1日 01:30", base, base, "America/New_York"),
                    needsConfirmation = true,
                    confidence = 0.6f,
                    reason = ParseReason.DST_OVERLAP,
                    alternatives = listOf(alternative),
                ),
            ),
        )
        val cases = listOf(
            case(
                "c1",
                "dst",
                Expect("RESOLVED", "INSTANT", false, overlapMoment, overlapMoment, confirm = true, reason = "DST_OVERLAP", alternatives = 1),
                zoneId = "America/New_York",
            ),
        )

        val report = TimeBench.evaluate(cases, normalizer)

        assertEquals(1, report.dstTotal)
        assertEquals(1, report.dstCorrect)
    }

    @Test
    fun `时刻指标只在 INSTANT 与 HOUR 上统计`() {
        val normalizer = StubNormalizer(
            mapOf(
                "明天" to resolved("明天", "2026-11-21T00:00", "2026-11-22T00:00", TimePrecision.DAY),
                "明天9点" to resolved("明天9点", "2026-11-21T09:00", "2026-11-21T10:00"),
            ),
        )
        val cases = listOf(
            case("c1", "明天", Expect("RESOLVED", "DAY", false, "2026-11-21T00:00", "2026-11-22T00:00")),
            case("c2", "明天9点", Expect("RESOLVED", "HOUR", false, "2026-11-21T09:00", "2026-11-21T10:00")),
        )

        val report = TimeBench.evaluate(cases, normalizer)

        assertEquals("只有 HOUR 那条进入时刻统计", 1, report.clockTotal)
        assertEquals(1, report.clockCorrect)
        assertEquals(2, report.dateTotal)
    }
}
