package cn.edu.csu.loogic.app

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** 最近消息时间展示：当天只显示时分，非当天显示月-日 + 时分。 */
class MessageTimeFormatterTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    @Test
    fun `当天消息只显示时分`() {
        val now = epoch(2026, 12, 5, 9, 30)
        val received = epoch(2026, 12, 5, 8, 15)

        assertEquals("08:15", MessageTimeFormatter.format(received, now, zone))
    }

    @Test
    fun `非当天消息显示月日与时分`() {
        val now = epoch(2026, 12, 5, 9, 30)
        val received = epoch(2026, 12, 4, 23, 50)

        assertEquals("12-04 23:50", MessageTimeFormatter.format(received, now, zone))
    }

    @Test
    fun `跨年消息也显示月日`() {
        val now = epoch(2027, 1, 1, 0, 5)
        val received = epoch(2026, 12, 31, 23, 55)

        assertEquals("12-31 23:55", MessageTimeFormatter.format(received, now, zone))
    }
}
