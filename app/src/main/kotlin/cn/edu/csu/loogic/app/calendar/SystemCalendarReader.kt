package cn.edu.csu.loogic.app.calendar

import android.content.Context
import android.provider.CalendarContract
import cn.edu.csu.loogic.core.schedule.BlockSource
import cn.edu.csu.loogic.core.schedule.TimeBlock

/**
 * 读取系统日历里的已有事件，用于写日历前的冲突检测。
 *
 * 限制：全天事件在日历里以 UTC 零点存储，这里按原值映射，时区细节可能有偏差；
 * 未授予日历权限时返回空列表（不阻塞确认流程）。
 */
class SystemCalendarReader(private val context: Context) {

    fun eventsBetween(startMillis: Long, endMillis: Long): List<TimeBlock> {
        if (!CalendarPermissions.granted(context)) return emptyList()

        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
        )
        val selection = "${CalendarContract.Events.DTSTART} < ? AND " +
            "${CalendarContract.Events.DTEND} > ? AND " +
            "${CalendarContract.Events.DELETED} = 0"

        return runCatching {
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                projection,
                selection,
                arrayOf(endMillis.toString(), startMillis.toString()),
                null,
            )?.use { cursor ->
                val blocks = mutableListOf<TimeBlock>()
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val title = cursor.getString(1) ?: "已有日程"
                    val start = cursor.getLong(2)
                    val end = if (cursor.isNull(3)) start else cursor.getLong(3)
                    if (end <= start) continue
                    blocks += TimeBlock(
                        id = "sys:$id",
                        title = title,
                        startMillis = start,
                        endMillis = end,
                        source = BlockSource.CALENDAR,
                        movable = false,
                    )
                }
                blocks
            }
        }.getOrNull() ?: emptyList()
    }
}
