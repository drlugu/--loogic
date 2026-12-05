package cn.edu.csu.loogic.app.calendar

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import cn.edu.csu.loogic.core.schedule.BlockSource
import cn.edu.csu.loogic.core.schedule.TimeBlock

/**
 * 读取系统日历里已有的事件，用于写日历前的冲突检测。
 *
 * 使用 `CalendarContract.Instances` 而不是 `Events`：Instances 由系统**展开重复事件**，
 * 因此 RRULE 日程能按实际发生次数参与冲突检测（此前用 Events 只看到首条实例）。
 *
 * 限制：全天事件在 Instances 里仍以 UTC 表示日期，交由 [CalendarEventTimeMapper] 还原到本机时区；
 * 时区通过 [zoneIdProvider] 在每次查询时读取（设备时区/用户覆盖时区可能在运行期变化），
 * 未授予日历权限时返回空列表（不阻塞确认流程）。
 */
class SystemCalendarReader(
    private val context: Context,
    private val zoneIdProvider: () -> String = { java.util.TimeZone.getDefault().id },
) {

    fun eventsBetween(startMillis: Long, endMillis: Long): List<TimeBlock> {
        if (!CalendarPermissions.granted(context)) return emptyList()

        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, startMillis)
        ContentUris.appendId(builder, endMillis)

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
        )

        return runCatching {
            context.contentResolver.query(builder.build(), projection, null, null, null)?.use { cursor ->
                val blocks = mutableListOf<TimeBlock>()
                while (cursor.moveToNext()) {
                    val eventId = cursor.getLong(0)
                    val title = cursor.getString(1) ?: "已有日程"
                    val begin = cursor.getLong(2)
                    val end = if (cursor.isNull(3)) null else cursor.getLong(3)
                    val allDay = cursor.getInt(4) == 1

                    val range = CalendarEventTimeMapper.range(begin, end, allDay, zoneIdProvider()) ?: continue
                    blocks += TimeBlock(
                        id = "sys:$eventId:$begin",
                        title = title,
                        startMillis = range.startMillis,
                        endMillis = range.endMillis,
                        source = BlockSource.CALENDAR,
                        movable = false,
                    )
                }
                blocks
            }
        }.getOrNull() ?: emptyList()
    }
}
