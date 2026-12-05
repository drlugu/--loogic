package cn.edu.csu.loogic.core.commitment

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1：日期识别。
 *
 * 全部使用固定基准时间与显式时区，不依赖执行时的系统日期。
 */
class DateRuleNormalizerTest {

    private val normalizer: TimeNormalizer = DateRuleNormalizer()

    private val zoneId: String = "Asia/Shanghai"
    private val zone: ZoneId = ZoneId.of(zoneId)

    /** 2026-11-20（周五）10:00 +08:00 */
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun localDateOf(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    private fun millisOf(date: LocalDate): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    // ---- 绝对日期 ----

    @Test
    fun `中文完整日期解析为整天窗口`() {
        val result = normalizer.parse("2026年11月23日交材料", base, zoneId)

        assertEquals(TimePrecision.DAY, result.expr.precision)
        assertFalse(result.expr.isDeadline)
        assertTrue("整天窗口占用时间", result.expr.occupiesTime)
        assertEquals("2026年11月23日", result.expr.raw)
        assertEquals(millisOf(LocalDate.of(2026, 11, 23)), result.expr.startMillis)
        assertEquals(millisOf(LocalDate.of(2026, 11, 24)), result.expr.endMillis)
    }

    @Test
    fun `横线日期解析为整天窗口`() {
        val result = normalizer.parse("2026-11-23 开会", base, zoneId)

        assertEquals(LocalDate.of(2026, 11, 23), localDateOf(result.expr.startMillis!!))
        assertEquals("2026-11-23", result.expr.raw)
    }

    @Test
    fun `斜杠日期解析为整天窗口`() {
        val result = normalizer.parse("2026/11/23", base, zoneId)

        assertEquals(LocalDate.of(2026, 11, 23), localDateOf(result.expr.startMillis!!))
        assertEquals(TimePrecision.DAY, result.expr.precision)
    }

    // ---- 相对日 ----

    @Test
    fun `今天以消息接收日为准`() {
        val result = normalizer.parse("今天有事", base, zoneId)

        assertEquals(LocalDate.of(2026, 11, 20), localDateOf(result.expr.startMillis!!))
        assertEquals("今天", result.expr.raw)
    }

    @Test
    fun `明天是接收日加一天`() {
        val result = normalizer.parse("明天开会", base, zoneId)

        assertEquals(LocalDate.of(2026, 11, 21), localDateOf(result.expr.startMillis!!))
    }

    @Test
    fun `后天是接收日加两天`() {
        val result = normalizer.parse("后天交报告", base, zoneId)

        assertEquals(LocalDate.of(2026, 11, 22), localDateOf(result.expr.startMillis!!))
    }

    @Test
    fun `相对日不依赖系统当前时间 只看消息时间`() {
        val anotherBase = LocalDateTime.of(2027, 3, 1, 8, 30).atZone(zone).toInstant().toEpochMilli()

        val first = normalizer.parse("明天", base, zoneId)
        val second = normalizer.parse("明天", anotherBase, zoneId)

        assertEquals(LocalDate.of(2026, 11, 21), localDateOf(first.expr.startMillis!!))
        assertEquals(LocalDate.of(2027, 3, 2), localDateOf(second.expr.startMillis!!))
    }

    @Test
    fun `跨月相对日正确`() {
        val endOfMonth = LocalDateTime.of(2026, 11, 30, 22, 0).atZone(zone).toInstant().toEpochMilli()

        val result = normalizer.parse("明天", endOfMonth, zoneId)

        assertEquals(LocalDate.of(2026, 12, 1), localDateOf(result.expr.startMillis!!))
    }

    // ---- 时区 ----

    @Test
    fun `按传入时区计算毫秒`() {
        val result = normalizer.parse("2026-11-23", base, "UTC")

        val utcStart = LocalDate.of(2026, 11, 23).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertEquals(utcStart, result.expr.startMillis)
        assertEquals("UTC", result.expr.parseZoneId)
        assertFalse("与上海时区不应相同", result.expr.startMillis == millisOf(LocalDate.of(2026, 11, 23)))
    }

    // ---- 不允许的表达 ----

    @Test
    fun `缺少年份的日期不推断年份`() {
        val result = normalizer.parse("11月23日交材料", base, zoneId)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.MISSING_YEAR, result.reason)
        assertTrue(result.needsConfirmation)
        assertNull(result.expr.startMillis)
        assertEquals("11月23日", result.expr.raw)
    }

    @Test
    fun `无效日期不静默修正`() {
        val invalidMonth = normalizer.parse("2026年13月45日", base, zoneId)
        val invalidDay = normalizer.parse("2026-02-30", base, zoneId)

        assertEquals(ParseReason.INVALID_INPUT, invalidMonth.reason)
        assertEquals(TimePrecision.VAGUE, invalidMonth.expr.precision)
        assertNull(invalidMonth.expr.startMillis)

        assertEquals(ParseReason.INVALID_INPUT, invalidDay.reason)
        assertEquals(TimePrecision.VAGUE, invalidDay.expr.precision)
    }

    @Test
    fun `周几表达解析为当天整天窗口`() {
        // base = 2026-11-20（周五）
        val friday = normalizer.parse("周五开会", base, zoneId)
        assertEquals(TimePrecision.DAY, friday.expr.precision)
        assertEquals(millisOf(LocalDate.of(2026, 11, 20)), friday.expr.startMillis)
        assertEquals(millisOf(LocalDate.of(2026, 11, 21)), friday.expr.endMillis)
        assertNull(friday.reason)

        val nextFriday = normalizer.parse("下周五见", base, zoneId)
        assertEquals(millisOf(LocalDate.of(2026, 11, 27)), nextFriday.expr.startMillis)
        assertEquals(millisOf(LocalDate.of(2026, 11, 28)), nextFriday.expr.endMillis)
    }

    @Test
    fun `已经过去的周几不猜 给出歧义原因`() {
        // base 是周五，本周三已过去
        val past = normalizer.parse("这周三", base, zoneId)
        assertEquals(TimePrecision.VAGUE, past.expr.precision)
        assertEquals(ParseReason.AMBIGUOUS_WEEK, past.reason)
        assertTrue(past.needsConfirmation)
    }

    @Test
    fun `下周与周末给出各自的模糊原因`() {
        assertEquals(ParseReason.AMBIGUOUS_WEEK, normalizer.parse("下周再说", base, zoneId).reason)
        assertEquals(ParseReason.AMBIGUOUS_SPAN, normalizer.parse("周末一起吃饭", base, zoneId).reason)
    }

    @Test
    fun `时刻与截止属于后续阶段 暂不解析`() {
        // 注意：「周五前交报告」不在此列表——P1 只认日期的解析器会把「周五」当日期；
        // 截止优先由 CompositeTimeNormalizer（DeadlineRuleNormalizer）保证，见 CompositeTimeNormalizerTest。
        listOf("上午九点开会", "下午3点", "三天内完成").forEach { text ->
            val result = normalizer.parse(text, base, zoneId)
            assertEquals("应回退：$text", TimePrecision.VAGUE, result.expr.precision)
            assertTrue("应标记需确认：$text", result.needsConfirmation)
        }
    }

    @Test
    fun `没有任何时间表达时回退为模糊`() {
        val result = normalizer.parse("在吗", base, zoneId)

        assertEquals(ParseReason.UNSUPPORTED_FORMAT, result.reason)
        assertEquals("在吗", result.expr.raw)
        assertNull(result.expr.startMillis)
    }

    // ---- 多个表达式 ----

    @Test
    fun `多个日期只解析第一个并记录未处理`() {
        val result = normalizer.parse("明天开会，后天交报告", base, zoneId)

        assertEquals(LocalDate.of(2026, 11, 21), localDateOf(result.expr.startMillis!!))
        assertEquals(ParseReason.MULTIPLE_EXPRESSIONS, result.reason)
        assertTrue(result.needsConfirmation)
    }

    @Test
    fun `单个日期不需要确认`() {
        val result = normalizer.parse("明天开会", base, zoneId)

        assertFalse(result.needsConfirmation)
        assertNull(result.reason)
    }

    // ---- 契约一致性 ----

    @Test
    fun `解析结果满足冻结契约`() {
        val result = normalizer.parse("2026年11月23日", base, zoneId)

        assertEquals(zoneId, result.expr.parseZoneId)
        assertEquals(base, result.expr.baseMillis)
        assertEquals(TimeBaseSource.MESSAGE_RECEIVED, result.expr.baseSource)
        assertTrue(result.expr.hasResolvedWindow)
        assertFalse(result.expr.isPoint)
        assertEquals(
            "整天窗口长度应为 24 小时（无夏令时的时区）",
            86_400_000L,
            result.expr.durationMillis,
        )
    }

    @Test
    fun `输入校验沿用 P0 规则`() {
        assertThrows(IllegalArgumentException::class.java) { normalizer.parse("", base, zoneId) }
        assertThrows(IllegalArgumentException::class.java) { normalizer.parse("明天", 0L, zoneId) }
        assertThrows(IllegalArgumentException::class.java) { normalizer.parse("明天", base, "Mars/Olympus") }
    }

    // ---- 夏令时 ----

    @Test
    fun `夏令时缺口不顺延 而是明确报错`() {
        val santiago = ZoneId.of("America/Santiago")
        // 找一天：该时区的 00:00 在跳变中被跳过
        val gapDate = generateSequence(LocalDate.of(2026, 1, 1)) { it.plusDays(1) }
            .take(400)
            .firstOrNull { santiago.rules.getValidOffsets(it.atStartOfDay()).isEmpty() }

        assertTrue("测试前提：America/Santiago 2026 年应有 00:00 缺口", gapDate != null)

        val baseMillis = LocalDateTime.of(2026, 1, 15, 12, 0)
            .atZone(santiago)
            .toInstant()
            .toEpochMilli()
        val text = "${gapDate!!.year}年${gapDate.monthValue}月${gapDate.dayOfMonth}日"

        val result = normalizer.parse(text, baseMillis, santiago.id)

        assertEquals(ParseReason.DST_GAP, result.reason)
        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertNull("不得静默顺延出时间", result.expr.startMillis)
    }
}
