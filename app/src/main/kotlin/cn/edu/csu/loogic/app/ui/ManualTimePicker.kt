package cn.edu.csu.loogic.app.ui

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 手动改时间的唯一换算点（纯 JVM，可单测）。
 *
 * 关键约定：改时间对话框里**看到的日期/时刻**、以及「全天」的吸附，都按**解析时区**解释
 * （采集页可覆盖解析时区，默认跟随设备）。若用设备时区解释，覆盖时区的用户会看到
 * 「选了 15:00，卡片却显示别的时刻」的错位（T-84）。
 */
internal object ManualTimePicker {

    /** 与 `DatePickerDialog` 一致：month 为 0 基（0 = 一月）。 */
    fun pickedMillis(
        zoneId: String,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ): Long = LocalDateTime.of(year, month + 1, day, hour, minute)
        .atZone(zone(zoneId))
        .toInstant()
        .toEpochMilli()

    /** 指定时区下的墙钟时间（用于初始化日期/时刻选择器）。 */
    fun wallClock(zoneId: String, epochMillis: Long): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), zone(zoneId))

    /**
     * 「全天」的吸附区间：所选日期 00:00 → 次日 00:00（按解析时区）。
     *
     * 交给用户选「全天」时，期望的是一个完整的当地自然日；不能把"选中时刻 + 24 小时"当作全天
     * （那样 15:00 选全天会变成跨两个日期的 15:00—15:00）。夏令时切换日长度随当地日历（23/25 小时）。
     */
    fun dayWindow(zoneId: String, anchorMillis: Long): DayWindow {
        val zone = zone(zoneId)
        val date = Instant.ofEpochMilli(anchorMillis).atZone(zone).toLocalDate()
        return DayWindow(
            startMillis = date.atStartOfDay(zone).toInstant().toEpochMilli(),
            endMillis = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
        )
    }

    private fun zone(zoneId: String): ZoneId = ZoneId.of(zoneId)

    data class DayWindow(val startMillis: Long, val endMillis: Long)
}
