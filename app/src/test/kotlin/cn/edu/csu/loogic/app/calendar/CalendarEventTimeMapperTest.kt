package cn.edu.csu.loogic.app.calendar

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 系统日历事件时间映射：全天事件按 UTC 日期还原到本机时区。 */
class CalendarEventTimeMapperTest {

    private val zoneId = "Asia/Shanghai"

    private fun utcMidnight(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun localMidnight(date: LocalDate): Long =
        date.atStartOfDay(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    @Test
    fun `全天事件映射为本机时区的当天零点`() {
        val date = LocalDate.of(2026, 11, 21)
        val range = CalendarEventTimeMapper.range(
            dtStartMillis = utcMidnight(date),
            dtEndMillis = utcMidnight(date.plusDays(1)),
            allDay = true,
            zoneId = zoneId,
        )

        requireNotNull(range)
        assertEquals(localMidnight(date), range.startMillis)
        assertEquals(localMidnight(date.plusDays(1)), range.endMillis)
    }

    @Test
    fun `全天事件缺少结束时间时按一天处理`() {
        val date = LocalDate.of(2026, 11, 21)
        val range = CalendarEventTimeMapper.range(utcMidnight(date), null, true, zoneId)

        requireNotNull(range)
        assertEquals(localMidnight(date.plusDays(1)), range.endMillis)
    }

    @Test
    fun `定时事件按原毫秒透传`() {
        val start = LocalDateTime.of(2026, 11, 21, 9, 0).atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()
        val end = start + 3_600_000L

        val range = CalendarEventTimeMapper.range(start, end, false, zoneId)

        requireNotNull(range)
        assertEquals(start, range.startMillis)
        assertEquals(end, range.endMillis)
    }

    @Test
    fun `零时长或缺失时间的事件被忽略`() {
        val start = LocalDateTime.of(2026, 11, 21, 9, 0).atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

        assertNull(CalendarEventTimeMapper.range(start, start, false, zoneId))
        assertNull(CalendarEventTimeMapper.range(start, null, false, zoneId))
        assertNull(CalendarEventTimeMapper.range(0L, 0L, true, zoneId))
    }
}
