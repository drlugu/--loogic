package cn.edu.csu.loogic.core.commitment

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 时间语义的最终对照（T1-R3 冻结，T2 实现时间解析时必须照此输出）。
 *
 * | 表达 | 概念 | 形状 | 占用时间 |
 * |---|---|---|---|
 * | 周五交报告 | 整天窗口 | `[周五 00:00, 周六 00:00)` | 是 |
 * | 周五前交报告 | 精确截止 | 点 `[周六 00:00, 同]` | 否 |
 * | 周五当天完成 | 整天窗口 | 同"周五交报告" | 是 |
 * | 月底完成 | 精确截止 | 点 `[下月 1 日 00:00, 同]` | 否 |
 * | 三天内完成 | 相对窗口 | `[消息时间, 消息时间 + 72h)` | 是 |
 * | 这周内必须交 | 截止窗口 | `[消息时间, 下周一 00:00)`，截止取右边界 | 否 |
 * | 这个周末 | 跨日窗口 | `[周六 00:00, 周一 00:00)` | 是 |
 *
 * 本测试只断言**形状与业务含义**，不实现解析算法。
 */
class TimeExpressionSemanticsTest {

    private val zoneId: ZoneId = ZoneId.of("Asia/Shanghai")
    private val zone: String = zoneId.id
    private val base: Long = 1_764_000_000_000L

    private fun dayStart(date: LocalDate): Long =
        date.atStartOfDay(zoneId).toInstant().toEpochMilli()

    private val friday: LocalDate = LocalDate.of(2026, 11, 27)
    private val saturday: LocalDate = LocalDate.of(2026, 11, 28)
    private val monday: LocalDate = LocalDate.of(2026, 11, 30)
    private val nextMonth: LocalDate = LocalDate.of(2026, 12, 1)

    @Test
    fun `周五交报告 是整天窗口`() {
        val expr = TimeExpr.dayWindow("周五交报告", base, dayStart(friday), zone)

        assertEquals(TimePrecision.DAY, expr.precision)
        assertFalse(expr.isDeadline)
        assertEquals(dayStart(friday), expr.startMillis)
        assertEquals(dayStart(saturday), expr.endMillis)
        assertTrue("整天可安排，占用时间", expr.occupiesTime)
        assertEquals(24L * 60 * 60 * 1000, expr.durationMillis)
    }

    @Test
    fun `周五前交报告 是精确截止 且与整天窗口不同`() {
        val deadline = TimeExpr.deadlineAt("周五前交报告", base, dayStart(saturday), zone)
        val window = TimeExpr.dayWindow("周五交报告", base, dayStart(friday), zone)

        assertTrue(deadline.isDeadline)
        assertTrue(deadline.isPoint)
        assertEquals("截止时刻为周六 00:00", dayStart(saturday), deadline.startMillis)
        assertFalse("截止不占用时间", deadline.occupiesTime)
        assertEquals("截止是点，长度为 0", 0L, deadline.durationMillis)

        assertNotEquals(
            "截止点与整天窗口必须能区分",
            window.startMillis to window.endMillis,
            deadline.startMillis to deadline.endMillis,
        )
    }

    @Test
    fun `周五当天完成 与周五交报告同形`() {
        val a = TimeExpr.dayWindow("周五当天完成", base, dayStart(friday), zone)
        val b = TimeExpr.dayWindow("周五交报告", base, dayStart(friday), zone)

        assertEquals(a.startMillis, b.startMillis)
        assertEquals(a.endMillis, b.endMillis)
        assertEquals(a.isDeadline, b.isDeadline)
    }

    @Test
    fun `月底完成 是下月一日零点的精确截止`() {
        val expr = TimeExpr.deadlineAt("月底完成", base, dayStart(nextMonth), zone)

        assertTrue(expr.isDeadline)
        assertEquals(dayStart(nextMonth), expr.startMillis)
        assertFalse(expr.occupiesTime)
        assertTrue("必须晚于周五", (expr.startMillis ?: 0L) > dayStart(saturday))
    }

    @Test
    fun `三天内完成 是截止窗口 不占用整个窗口`() {
        val expr = TimeExpr.deadlineWindow(
            raw = "三天内完成",
            baseMillis = base,
            startMillis = base,
            endMillis = base + 3 * 86_400_000L,
            parseZoneId = zone,
        )

        assertEquals("起点必须等于消息时间，不能取当前时间", base, expr.startMillis)
        assertEquals(base, expr.baseMillis)
        assertEquals(72L * 60 * 60 * 1000, expr.durationMillis)
        assertTrue("是截止，不是日程占用", expr.isDeadline)
        assertFalse("截止窗口不占用整段时间", expr.occupiesTime)
        assertEquals("截止时刻取右边界", base + 3 * 86_400_000L, expr.deadlineMillis)
    }

    @Test
    fun `这周内必须交 是截止窗口 不占用时间`() {
        val expr = TimeExpr.deadlineWindow(
            raw = "这周内必须交",
            baseMillis = base,
            startMillis = base,
            endMillis = dayStart(monday),
            parseZoneId = zone,
        )

        assertTrue(expr.isDeadline)
        assertEquals(TimePrecision.RANGE, expr.precision)
        assertFalse("截止窗口不是占用，不能与整周会议误判冲突", expr.occupiesTime)
        assertEquals("截止时刻为右下界", dayStart(monday), expr.deadlineMillis)
    }

    @Test
    fun `这个周末 是左闭右开的两天窗口`() {
        val weekend = TimeExpr.window(
            raw = "这个周末",
            baseMillis = base,
            startMillis = dayStart(saturday),
            endMillis = dayStart(monday),
            precision = TimePrecision.RANGE,
            parseZoneId = zone,
        )

        assertEquals(dayStart(saturday), weekend.startMillis)
        assertEquals("结束边界是周一 00:00，不是周日 23:59", dayStart(monday), weekend.endMillis)
        assertEquals(2 * 86_400_000L, weekend.durationMillis)
        assertNull("窗口没有截止时刻", weekend.deadlineMillis)
    }
}
