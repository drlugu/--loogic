package cn.edu.csu.loogic.app.ui

import android.content.Context
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import cn.edu.csu.loogic.core.commitment.TimeExpr
import cn.edu.csu.loogic.core.commitment.TimePrecision
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 时间展示：所有界面只用这一套格式，避免"同一个时间两种写法"。 */
object TimeFormatter {

    private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private val DATE_ONLY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")

    fun describe(context: Context, time: TimeExpr?): String {
        if (time == null) return context.getString(R.string.confirm_time_missing)
        if (time.precision == TimePrecision.VAGUE) {
            return context.getString(R.string.confirm_time_vague, time.raw)
        }

        val zone = ZoneId.of(time.parseZoneId)
        val start = time.startMillis
        val end = time.endMillis
        if (start == null || end == null) {
            return context.getString(R.string.confirm_time_vague, time.raw)
        }

        return when {
            start == end -> format(start, zone, DATE_TIME)
            time.precision == TimePrecision.DAY -> {
                val s = format(start, zone, DATE_ONLY)
                val e = format(end - 1, zone, DATE_ONLY)
                if (s == e) context.getString(R.string.confirm_time_all_day, s) else "$s — $e"
            }
            else -> "${format(start, zone, DATE_TIME)} — ${format(end, zone, DATE_TIME)}"
        }
    }

    /**
     * 日历事件的时间展示：自然日区间显示「MM-dd 全天」（多天显示日期范围 + 全天），
     * 其余显示起止时刻。与待确认卡片使用同一套「全天」语义，避免 00:00—00:00 的困惑（T-86）。
     */
    fun describeCalendarEvent(context: Context, spec: CalendarEventSpec): String {
        val zone = runCatching { ZoneId.of(spec.timeZone) }.getOrDefault(ZoneId.systemDefault())
        if (spec.isAllDay) {
            val start = format(spec.startMillis, zone, DATE_ONLY)
            val end = format(spec.endMillis - 1, zone, DATE_ONLY)
            return if (start == end) {
                context.getString(R.string.calendar_event_all_day, start)
            } else {
                context.getString(R.string.calendar_event_all_day_range, start, end)
            }
        }
        return context.getString(
            R.string.calendar_event_range,
            format(spec.startMillis, zone),
            format(spec.endMillis, zone),
        )
    }

    fun format(millis: Long, zone: ZoneId, formatter: DateTimeFormatter = DATE_TIME): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).format(formatter)
}
