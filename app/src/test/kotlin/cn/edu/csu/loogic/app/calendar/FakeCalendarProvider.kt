package cn.edu.csu.loogic.app.calendar

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import org.robolectric.shadows.ShadowContentResolver

/**
 * 测试用的系统日历 Provider 替身。
 *
 * Robolectric 没有真实日历 Provider，这里注册一个最小实现，让
 * [SystemCalendarReader]/[SystemCalendarGateway] 的 SQL 查询、投影顺序与写入/删除调用
 * 都能在 JVM 内验证（真实 Provider 行为仍需真机）。
 */
class FakeCalendarProvider : ContentProvider() {

    data class CalendarRow(val id: Long, val primary: Boolean, val access: Int)

    data class InstanceRow(
        val eventId: Long,
        val title: String?,
        val begin: Long,
        val end: Long?,
        val allDay: Boolean,
    )

    var calendars: MutableList<CalendarRow> = mutableListOf(
        CalendarRow(1L, primary = true, access = CalendarContract.Calendars.CAL_ACCESS_OWNER),
    )
    var instances: MutableList<InstanceRow> = mutableListOf()
    var nextEventId: Long = 100L
    var deleteResult: Int = 1

    /** 为 true 时模拟系统日历 Provider 崩溃：instances 查询抛 SQLiteException。 */
    var throwOnInstancesQuery: Boolean = false

    val insertedEvents = mutableListOf<ContentValues>()
    val insertedReminders = mutableListOf<ContentValues>()
    val deletedEvents = mutableListOf<Long>()
    var lastQueryUri: Uri? = null

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? {
        lastQueryUri = uri
        if (throwOnInstancesQuery && uri.pathSegments.firstOrNull() == "instances") {
            throw android.database.sqlite.SQLiteException("模拟系统日历 Provider 崩溃：instances")
        }
        return when (uri.pathSegments.firstOrNull()) {
            "instances" -> MatrixCursor(projection).apply {
                instances.forEach { row ->
                    addRow(listOf<Any?>(row.eventId, row.title, row.begin, row.end, if (row.allDay) 1 else 0))
                }
            }
            "calendars" -> MatrixCursor(projection).apply {
                calendars.forEach { row ->
                    addRow(listOf<Any?>(row.id, if (row.primary) 1 else 0, row.access))
                }
            }
            else -> null
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        val safe = ContentValues(values ?: ContentValues())
        return when (uri.pathSegments.firstOrNull()) {
            "events" -> {
                insertedEvents += safe
                ContentUris.withAppendedId(uri, nextEventId++)
            }
            "reminders" -> {
                insertedReminders += safe
                ContentUris.withAppendedId(uri, 1L)
            }
            else -> null
        }
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int {
        uri.lastPathSegment?.toLongOrNull()?.let { deletedEvents += it }
        return deleteResult
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0

    override fun getType(uri: Uri): String? = null

    companion object {
        /** 在 Robolectric 环境注册并返回替身 Provider。 */
        fun install(): FakeCalendarProvider {
            val provider = FakeCalendarProvider()
            ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, provider)
            return provider
        }
    }
}
