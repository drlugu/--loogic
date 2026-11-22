package cn.edu.csu.loogic.core.commitment

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P3：截止时间解析。
 *
 * 核心不是"时间点算得对"，而是**业务语义不能错**：
 * 截止不占用时间、截止窗口只取右边界、截止与日程不能混淆。
 */
class DeadlineRuleNormalizerTest {

    private val normalizer: TimeNormalizer = DeadlineRuleNormalizer()

    private val zoneId = "Asia/Shanghai"
    private val zone: ZoneId = ZoneId.of(zoneId)

    /** 2026-11-20（周五）10:00 +08:00 */
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun at(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun localDate(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    // ---- 周五前 与 周五当天 ----

    @Test
    fun `周五前 是截止窗口 含周五整天`() {
        val result = normalizer.parse("周五前完成", base, zoneId)

        assertTrue("必须是截止", result.expr.isDeadline)
        assertEquals(TimePrecision.RANGE, result.expr.precision)
        assertEquals("起点是消息时间", base, result.expr.startMillis)
        assertEquals("右边界是周六 00:00", at(2026, 11, 21), result.expr.endMillis)
        assertFalse("截止不占用时间", result.expr.occupiesTime)
        assertNull(result.reason)
    }

    @Test
    fun `周五当天 是整天窗口 不是截止`() {
        val result = normalizer.parse("周五当天完成", base, zoneId)

        assertFalse("当天完成不是截止型", result.expr.isDeadline)
        assertEquals(TimePrecision.DAY, result.expr.precision)
        assertEquals(at(2026, 11, 20), result.expr.startMillis)
        assertEquals(at(2026, 11, 21), result.expr.endMillis)
        assertTrue("整天窗口占用时间", result.expr.occupiesTime)
    }

    @Test
    fun `周五前与周五当天形状不同`() {
        val deadline = normalizer.parse("周五前完成", base, zoneId)
        val window = normalizer.parse("周五当天完成", base, zoneId)

        assertTrue(deadline.expr.isDeadline != window.expr.isDeadline)
        assertTrue(deadline.expr.startMillis != window.expr.startMillis)
    }

    // ---- 月底前 ----

    @Test
    fun `月底前 边界是下月一日零点`() {
        val result = normalizer.parse("月底前完成", base, zoneId)

        assertTrue(result.expr.isDeadline)
        assertEquals(TimePrecision.RANGE, result.expr.precision)
        assertEquals(at(2026, 12, 1), result.expr.endMillis)
        assertFalse(result.expr.occupiesTime)
    }

    @Test
    fun `十二月的月底前 跨年到次年一月`() {
        val december = LocalDateTime.of(2026, 12, 15, 9, 0).atZone(zone).toInstant().toEpochMilli()

        val result = normalizer.parse("月底前完成", december, zoneId)

        assertEquals(at(2027, 1, 1), result.expr.endMillis)
        assertEquals(2027, localDate(result.expr.endMillis!!).year)
    }

    // ---- 三天内 ----

    @Test
    fun `三天内 严格是七十二小时`() {
        val result = normalizer.parse("三天内完成", base, zoneId)

        assertTrue(result.expr.isDeadline)
        assertEquals(base, result.expr.startMillis)
        assertEquals(base + 72L * 60 * 60 * 1000, result.expr.endMillis)
        assertEquals(72L * 60 * 60 * 1000, result.expr.durationMillis)
    }

    @Test
    fun `三天的窗口长度不受时区影响`() {
        val shanghai = normalizer.parse("三天内完成", base, "Asia/Shanghai")
        val utc = normalizer.parse("三天内完成", base, "UTC")

        assertEquals(72L * 60 * 60 * 1000, shanghai.expr.durationMillis)
        assertEquals(72L * 60 * 60 * 1000, utc.expr.durationMillis)
        assertTrue("起点相同但时区不同", shanghai.expr.parseZoneId != utc.expr.parseZoneId)
    }

    // ---- 本周内 ----

    @Test
    fun `本周内 边界是下周一零点`() {
        val result = normalizer.parse("本周内完成", base, zoneId)

        assertTrue(result.expr.isDeadline)
        assertEquals(base, result.expr.startMillis)
        assertEquals(at(2026, 11, 23), result.expr.endMillis)
    }

    // ---- 带时刻的截止 ----

    @Test
    fun `明天9点前 是截止点`() {
        val result = normalizer.parse("明天9点前提交", base, zoneId)

        assertTrue(result.expr.isDeadline)
        assertEquals(TimePrecision.INSTANT, result.expr.precision)
        assertTrue(result.expr.isPoint)
        assertEquals(at(2026, 11, 21, 9, 0), result.expr.startMillis)
        assertFalse(result.expr.occupiesTime)
    }

    @Test
    fun `明天下午5点前 换算成十七点截止`() {
        val result = normalizer.parse("明天下午5点前完成", base, zoneId)

        assertEquals(at(2026, 11, 21, 17, 0), result.expr.startMillis)
        assertTrue(result.expr.isDeadline)
    }

    // ---- 不能确定时 ----

    @Test
    fun `只有时刻的截止缺日期`() {
        val result = normalizer.parse("9点前完成", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.MISSING_DATE, result.reason)
        assertNull(result.expr.startMillis)
    }

    @Test
    fun `缺少年份的日期截止不推断年份`() {
        val result = normalizer.parse("11月23日前完成", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.MISSING_YEAR, result.reason)
    }

    @Test
    fun `已经过去的周几 不猜是本周还是下周`() {
        val saturday = LocalDateTime.of(2026, 11, 21, 10, 0).atZone(zone).toInstant().toEpochMilli()

        val result = normalizer.parse("周五前完成", saturday, zoneId)

        assertEquals(ParseReason.AMBIGUOUS_WEEK, result.reason)
        assertEquals(TimePrecision.VAGUE, result.expr.precision)
    }

    @Test
    fun `尽快 没有可靠边界`() {
        val result = normalizer.parse("尽快完成", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.UNBOUNDED, result.reason)
    }

    @Test
    fun `不是截止的表达交回后续解析器`() {
        val result = normalizer.parse("明天9点开会", base, zoneId)

        assertEquals(ParseReason.UNSUPPORTED_FORMAT, result.reason)
    }

    // ---- 与 Mapper 的语义一致性 ----

    @Test
    fun `截止不产生占用块 只产生零时长截止点`() {
        val expr = normalizer.parse("周五前完成", base, zoneId).expr

        assertNull(
            "截止不得被当成会议占用",
            CommitmentScheduleMapper.toOccupancyBlock(expr, id = "c-1", title = "交报告"),
        )

        val deadlineBlock = requireNotNull(CommitmentScheduleMapper.toDeadlineBlock(expr, id = "c-1", title = "交报告"))
        assertTrue(deadlineBlock.isInstant)
        assertEquals(0L, deadlineBlock.durationMillis)
        assertEquals("截止点取窗口右边界", expr.endMillis, deadlineBlock.startMillis)
    }

    @Test
    fun `带时刻的截止也映射为零时长点`() {
        val expr = normalizer.parse("明天9点前提交", base, zoneId).expr

        assertNull(CommitmentScheduleMapper.toOccupancyBlock(expr, id = "c-2", title = "提交"))
        val block = requireNotNull(CommitmentScheduleMapper.toDeadlineBlock(expr, id = "c-2", title = "提交"))
        assertEquals(at(2026, 11, 21, 9, 0), block.startMillis)
        assertEquals(0L, block.durationMillis)
    }

    // ---- 夏令时 ----

    @Test
    fun `截止落在夏令时缺口时明确报错`() {
        val newYork = ZoneId.of("America/New_York")
        val baseNy = LocalDateTime.of(2026, 1, 15, 12, 0).atZone(newYork).toInstant().toEpochMilli()

        val result = normalizer.parse("2026年3月8日 02:30前提交", baseNy, newYork.id)

        assertEquals(ParseReason.DST_GAP, result.reason)
        assertEquals(TimePrecision.VAGUE, result.expr.precision)
    }

    @Test
    fun `截止落在夏令时重复时刻时给出两个候选`() {
        val newYork = ZoneId.of("America/New_York")
        val baseNy = LocalDateTime.of(2026, 1, 15, 12, 0).atZone(newYork).toInstant().toEpochMilli()

        val result = normalizer.parse("2026年11月1日 01:30前提交", baseNy, newYork.id)

        assertEquals(ParseReason.DST_OVERLAP, result.reason)
        assertTrue(result.needsConfirmation)
        assertEquals(1, result.alternatives.size)
        assertTrue(
            "候选必须是较晚的那个时刻",
            (result.alternatives.first().startMillis ?: 0L) > (result.expr.startMillis ?: 0L),
        )
        assertEquals(result.expr.baseMillis, result.alternatives.first().baseMillis)
        assertEquals(result.expr.parseZoneId, result.alternatives.first().parseZoneId)
    }

    // ---- 契约一致性 ----

    @Test
    fun `截止窗口满足冻结契约`() {
        val expr = normalizer.parse("周五前完成", base, zoneId).expr

        assertEquals(zoneId, expr.parseZoneId)
        assertEquals(base, expr.baseMillis)
        assertTrue(expr.isDeadline)
        assertFalse(expr.occupiesTime)
        assertEquals("截止时刻取右边界", expr.endMillis, expr.deadlineMillis)
        assertTrue(expr.hasResolvedWindow)
    }
}
