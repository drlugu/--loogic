package cn.edu.csu.loogic.app.calendar

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec

/** 日历读写的最小接口，便于在没有设备时替换实现做单元测试。 */
interface CalendarGateway {
    fun primaryCalendarId(): Long?
    fun insert(spec: CalendarEventSpec): Long?
    fun delete(eventId: Long): Boolean
}

/**
 * 基于 `CalendarContract` 的系统日历实现。
 *
 * 约定：
 * - 只操作**用户已有日历**，不新建账户；
 * - 写入失败返回 null，由上层提示，不静默丢数据；
 * - 提醒同时写 `Reminders` 表（系统日历提醒），App 内提醒由 [cn.edu.csu.loogic.app.reminder.ReminderScheduler] 负责。
 */
class SystemCalendarGateway(private val context: Context) : CalendarGateway {

    override fun primaryCalendarId(): Long? {
        if (!hasPermission()) return null
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        )
        val uri = CalendarContract.Calendars.CONTENT_URI
        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                var fallback: Long? = null
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val primary = cursor.getInt(1) == 1
                    val access = cursor.getInt(2)
                    if (access < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                    if (primary) return id
                    if (fallback == null) fallback = id
                }
                fallback
            }
        }.getOrNull()
    }

    override fun insert(spec: CalendarEventSpec): Long? {
        if (!hasPermission()) return null
        val calendarId = primaryCalendarId() ?: return null

        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, spec.title)
            put(CalendarContract.Events.DESCRIPTION, spec.description)
            put(CalendarContract.Events.DTSTART, spec.startMillis)
            put(CalendarContract.Events.DTEND, spec.endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, spec.timeZone)
            put(CalendarContract.Events.HAS_ALARM, if (spec.reminderMinutes > 0) 1 else 0)
        }

        return runCatching {
            val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: return null
            val eventId = ContentUris.parseId(uri)
            if (spec.reminderMinutes > 0) {
                val reminder = ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, eventId)
                    put(CalendarContract.Reminders.MINUTES, spec.reminderMinutes)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                }
                context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminder)
            }
            eventId
        }.getOrNull()
    }

    override fun delete(eventId: Long): Boolean = runCatching {
        if (!hasPermission()) return false
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        context.contentResolver.delete(uri, null, null) > 0
    }.getOrDefault(false)

    private fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
}

object CalendarPermissions {

    val REQUIRED: Array<String> = arrayOf(
        Manifest.permission.READ_CALENDAR,
        Manifest.permission.WRITE_CALENDAR,
    )

    fun granted(context: Context): Boolean = REQUIRED.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
}
