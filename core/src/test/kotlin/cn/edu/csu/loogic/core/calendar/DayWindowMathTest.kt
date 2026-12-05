package cn.edu.csu.loogic.core.calendar

import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 自然日区间判定：两端均为当地零点才视为「全天」（夏令时 23/25 小时仍成立）。 */
class DayWindowMathTest {

    @Test
    fun `当地零点到次日零点判定为全天`() {
        val start = Instant.parse("2026-07-31T16:00:00Z").toEpochMilli() // 2026-08-01 00:00 +08
        val end = Instant.parse("2026-08-01T16:00:00Z").toEpochMilli()   // 2026-08-02 00:00 +08

        assertTrue(DayWindowMath.isAllDay(start, end, "Asia/Shanghai"))
    }

    @Test
    fun `非当地零点的区间不是全天`() {
        val start = Instant.parse("2026-08-01T05:00:00Z").toEpochMilli() // 13:00 +08
        val end = Instant.parse("2026-08-01T06:00:00Z").toEpochMilli()

        assertFalse(DayWindowMath.isAllDay(start, end, "Asia/Shanghai"))
    }

    @Test
    fun `夏令时切换日的当地自然日仍然判定为全天`() {
        // 2026-03-08 美东进入夏令时：当地这一天只有 23 小时
        val start = Instant.parse("2026-03-08T05:00:00Z").toEpochMilli() // 00:00 EST
        val end = Instant.parse("2026-03-09T04:00:00Z").toEpochMilli()   // 次日 00:00 EDT

        assertTrue(DayWindowMath.isAllDay(start, end, "America/New_York"))
    }

    @Test
    fun `全天判定按时区解释同一毫秒在不同时区结论不同`() {
        val start = Instant.parse("2026-08-01T00:00:00Z").toEpochMilli()
        val end = Instant.parse("2026-08-02T00:00:00Z").toEpochMilli()

        assertTrue("UTC 下是当地自然日", DayWindowMath.isAllDay(start, end, "UTC"))
        assertFalse("+08 时区下 08:00 不是零点", DayWindowMath.isAllDay(start, end, "Asia/Shanghai"))
    }

    @Test
    fun `非法时区与空区间不崩且判为否`() {
        val start = Instant.parse("2026-08-01T00:00:00Z").toEpochMilli()

        assertFalse(DayWindowMath.isAllDay(start, start + 24 * 60 * 60 * 1000L, "Mars/Olympus"))
        assertFalse(DayWindowMath.isAllDay(start, start, "UTC"))
    }
}
