package cn.edu.csu.loogic.core.calendar

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 「全天/日期型」区间的判定（纯 JVM）。
 *
 * 规则：区间两端都是指定时区的**当地零点**时视为自然日区间；夏令时切换日按当地日历
 * （23/25 小时）同样成立。仅用于展示文案（「XX 全天」），不改变写入系统日历的字段。
 */
object DayWindowMath {

    fun isAllDay(startMillis: Long, endMillis: Long, zoneId: String): Boolean {
        if (endMillis <= startMillis) return false
        val zone = runCatching { ZoneId.of(zoneId) }.getOrNull() ?: return false
        return isLocalMidnight(startMillis, zone) && isLocalMidnight(endMillis, zone)
    }

    private fun isLocalMidnight(millis: Long, zone: ZoneId): Boolean =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalTime() == LocalTime.MIDNIGHT
}
