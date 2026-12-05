package cn.edu.csu.loogic.app.calendar

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

data class EventTimeRange(val startMillis: Long, val endMillis: Long)

/**
 * 系统日历事件时间 → 本机时区的绝对毫秒。
 *
 * 关键点：**全天事件在 CalendarContract 里以 UTC 零点存储**。
 * 若直接把毫秒当地本地时间用，在多时区会整体偏移（例如 UTC+8 下会变成当天 08:00），
 * 冲突检测就会算错。这里按 UTC 日期取出"哪一天"，再映射到本机时区的当天零点。
 */
object CalendarEventTimeMapper {

    fun range(
        dtStartMillis: Long,
        dtEndMillis: Long?,
        allDay: Boolean,
        zoneId: String,
    ): EventTimeRange? {
        if (dtStartMillis <= 0L) return null
        val zone = ZoneId.of(zoneId)

        return if (allDay) {
            val startDate = Instant.ofEpochMilli(dtStartMillis).atZone(ZoneOffset.UTC).toLocalDate()
            val endDate = if (dtEndMillis != null && dtEndMillis > dtStartMillis) {
                Instant.ofEpochMilli(dtEndMillis).atZone(ZoneOffset.UTC).toLocalDate()
            } else {
                startDate.plusDays(1)
            }
            val start = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = endDate.atStartOfDay(zone).toInstant().toEpochMilli()
            if (end <= start) null else EventTimeRange(start, end)
        } else {
            val end = dtEndMillis ?: dtStartMillis
            if (end <= dtStartMillis) null else EventTimeRange(dtStartMillis, end)
        }
    }
}
