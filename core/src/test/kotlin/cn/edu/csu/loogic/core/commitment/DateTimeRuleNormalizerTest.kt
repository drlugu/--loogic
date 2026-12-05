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
 * P2：日期 + 时刻组合解析。
 *
 * 全部使用固定基准时间与显式时区，不依赖执行时的系统日期。
 */
class DateTimeRuleNormalizerTest {

    private val normalizer: TimeNormalizer = DateTimeRuleNormalizer()

    private val zoneId = "Asia/Shanghai"
    private val zone: ZoneId = ZoneId.of(zoneId)

    /** 2026-11-20（周五）10:00 +08:00 */
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun millis(date: LocalDate, hour: Int, minute: Int = 0, zoneId: String = this.zoneId): Long =
        LocalDateTime.of(date, java.time.LocalTime.of(hour, minute))
            .atZone(ZoneId.of(zoneId))
            .toInstant()
            .toEpochMilli()

    private fun day(offset: Long): LocalDate = LocalDate.of(2026, 11, 20).plusDays(offset)

    // ---- 允许的输入 ----

    @Test
    fun `明天上午九点 解析为上午整点窗口`() {
        val result = normalizer.parse("明天上午九点开会", base, zoneId)

        assertEquals(TimePrecision.HOUR, result.expr.precision)
        assertEquals(millis(day(1), 9), result.expr.startMillis)
        assertEquals(millis(day(1), 10), result.expr.endMillis)
        assertEquals("明天上午九点", result.expr.raw)
        assertFalse(result.needsConfirmation)
    }

    @Test
    fun `明天下午三点 解析为十五点`() {
        val result = normalizer.parse("明天下午三点见", base, zoneId)

        assertEquals(millis(day(1), 15), result.expr.startMillis)
        assertEquals(millis(day(1), 16), result.expr.endMillis)
    }

    @Test
    fun `今天晚上八点 解析为二十点`() {
        val result = normalizer.parse("今天晚上八点吃饭", base, zoneId)

        assertEquals(millis(day(0), 20), result.expr.startMillis)
    }

    @Test
    fun `带分钟的绝对日期时刻解析为瞬时点`() {
        val result = normalizer.parse("2026年11月23日 09:30 开会", base, zoneId)

        assertEquals(TimePrecision.INSTANT, result.expr.precision)
        assertTrue(result.expr.isPoint)
        assertEquals(millis(LocalDate.of(2026, 11, 23), 9, 30), result.expr.startMillis)
        assertEquals(result.expr.startMillis, result.expr.endMillis)
    }

    @Test
    fun `ISO 日期加时刻解析为瞬时点`() {
        val result = normalizer.parse("2026-11-23 09:00", base, zoneId)

        assertEquals(TimePrecision.INSTANT, result.expr.precision)
        assertEquals(millis(LocalDate.of(2026, 11, 23), 9, 0), result.expr.startMillis)
    }

    @Test
    fun `明天九点到十一点 解析为时间段`() {
        val result = normalizer.parse("明天9点到11点", base, zoneId)

        assertEquals(TimePrecision.HOUR, result.expr.precision)
        assertEquals(millis(day(1), 9), result.expr.startMillis)
        assertEquals(millis(day(1), 11), result.expr.endMillis)
        assertEquals(2 * 60 * 60 * 1000L, result.expr.durationMillis)
    }

    @Test
    fun `带横线的时刻区间也识别`() {
        val result = normalizer.parse("2026-11-23 09:00-11:00", base, zoneId)

        assertEquals(millis(LocalDate.of(2026, 11, 23), 9), result.expr.startMillis)
        assertEquals(millis(LocalDate.of(2026, 11, 23), 11), result.expr.endMillis)
    }

    @Test
    fun `跨日时间段落到次日`() {
        val result = normalizer.parse("明天23点到1点", base, zoneId)

        assertEquals(TimePrecision.RANGE, result.expr.precision)
        assertEquals(millis(day(1), 23), result.expr.startMillis)
        assertEquals(millis(day(2), 1), result.expr.endMillis)
    }

    @Test
    fun `只有时段时给出时段窗口 不落成具体时刻`() {
        val result = normalizer.parse("明天下午", base, zoneId)

        assertEquals(TimePrecision.HALF_DAY, result.expr.precision)
        assertEquals(millis(day(1), 12), result.expr.startMillis)
        assertEquals(millis(day(1), 18), result.expr.endMillis)
        assertEquals("明天下午", result.expr.raw)
        assertFalse("时段窗口不是猜测，不需要强制确认", result.needsConfirmation)
    }

    @Test
    fun `十二小时制的中午十二点不越界`() {
        val result = normalizer.parse("明天中午12点", base, zoneId)

        assertEquals(millis(day(1), 12), result.expr.startMillis)
    }

    @Test
    fun `二十四小时制深夜时刻正确`() {
        val result = normalizer.parse("明天23:30", base, zoneId)

        assertEquals(TimePrecision.INSTANT, result.expr.precision)
        assertEquals(millis(day(1), 23, 30), result.expr.startMillis)
    }

    // ---- 不允许 / 无法表达 ----

    @Test
    fun `只有时刻没有日期 不补日期`() {
        val result = normalizer.parse("上午九点开会", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.MISSING_DATE, result.reason)
        assertNull(result.expr.startMillis)
    }

    @Test
    fun `缺少年份的日期加时刻 不推断年份`() {
        val result = normalizer.parse("11月23日9点", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.MISSING_YEAR, result.reason)
    }

    @Test
    fun `无效时刻被拒绝`() {
        val result = normalizer.parse("明天25:90", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.INVALID_INPUT, result.reason)
        assertTrue(result.needsConfirmation)
    }

    @Test
    fun `半点等无法表达的时刻整体回退 不留下日期`() {
        listOf("明天三点半", "明天点多", "明天9点以后").forEach { text ->
            val result = normalizer.parse(text, base, zoneId)
            assertEquals("应回退：$text", TimePrecision.VAGUE, result.expr.precision)
            assertEquals("应回退：$text", ParseReason.UNSUPPORTED_FORMAT, result.reason)
        }
    }

    @Test
    fun `起止相同的区间判为无效输入`() {
        val result = normalizer.parse("明天9点到9点", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.INVALID_INPUT, result.reason)
    }

    @Test
    fun `截止表达属于 P3 暂不解析`() {
        val result = normalizer.parse("明天9点前交", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.UNSUPPORTED_FORMAT, result.reason)
    }

    @Test
    fun `周几加时刻解析为当天时刻窗口`() {
        // base = 2026-11-20（周五）10:00
        val todayFriday = normalizer.parse("周五9点开会", base, zoneId)
        assertEquals(TimePrecision.HOUR, todayFriday.expr.precision)
        assertEquals(millis(day(0), 9), todayFriday.expr.startMillis)
        assertEquals(millis(day(0), 10), todayFriday.expr.endMillis)

        val nextWednesday = normalizer.parse("下周三下午三点开会", base, zoneId)
        assertEquals(TimePrecision.HOUR, nextWednesday.expr.precision)
        assertEquals(millis(day(5), 15), nextWednesday.expr.startMillis)
        assertEquals(millis(day(5), 16), nextWednesday.expr.endMillis)
    }

    @Test
    fun `已经过去的周几加时刻仍是歧义`() {
        val result = normalizer.parse("这周三9点开会", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.AMBIGUOUS_WEEK, result.reason)
        assertTrue(result.needsConfirmation)
    }

    // ---- 多个表达式 ----

    @Test
    fun `多个时间只解析第一个 保留完整原文`() {
        val text = "明天9点开会，后天10点交报告"
        val result = normalizer.parse(text, base, zoneId)

        assertEquals(millis(day(1), 9), result.expr.startMillis)
        assertEquals(ParseReason.MULTIPLE_EXPRESSIONS, result.reason)
        assertTrue(result.needsConfirmation)
        assertEquals("多个表达式时必须保留完整原文", text, result.expr.raw)
    }

    // ---- 归一化 ----

    @Test
    fun `全角数字与全角冒号被正确识别`() {
        val result = normalizer.parse("２０２６年１１月２３日 ０９：３０", base, zoneId)

        assertEquals(TimePrecision.INSTANT, result.expr.precision)
        assertEquals(millis(LocalDate.of(2026, 11, 23), 9, 30), result.expr.startMillis)
    }

    // ---- 时区与基准 ----

    @Test
    fun `按传入时区换算`() {
        val shanghai = normalizer.parse("明天9点", base, "Asia/Shanghai")
        val utc = normalizer.parse("明天9点", base, "UTC")

        assertEquals(millis(day(1), 9, 0, "Asia/Shanghai"), shanghai.expr.startMillis)
        assertEquals(millis(day(1), 9, 0, "UTC"), utc.expr.startMillis)
        assertEquals("UTC", utc.expr.parseZoneId)
        assertFalse(shanghai.expr.startMillis == utc.expr.startMillis)
    }

    @Test
    fun `相对日期以消息接收时间为基准`() {
        val another = LocalDateTime.of(2027, 3, 1, 8, 0).atZone(zone).toInstant().toEpochMilli()

        val first = normalizer.parse("明天9点", base, zoneId)
        val second = normalizer.parse("明天9点", another, zoneId)

        assertEquals(millis(LocalDate.of(2026, 11, 21), 9), first.expr.startMillis)
        assertEquals(millis(LocalDate.of(2027, 3, 2), 9), second.expr.startMillis)
    }

    // ---- 契约一致性 ----

    @Test
    fun `解析结果满足冻结契约`() {
        val result = normalizer.parse("明天下午三点", base, zoneId)

        assertEquals(zoneId, result.expr.parseZoneId)
        assertEquals(base, result.expr.baseMillis)
        assertEquals(TimeBaseSource.MESSAGE_RECEIVED, result.expr.baseSource)
        assertTrue(result.expr.hasResolvedWindow)
        assertFalse(result.expr.isDeadline)
        assertTrue("时间段占用时间", result.expr.occupiesTime)
        assertEquals(60 * 60 * 1000L, result.expr.durationMillis)
    }
}
