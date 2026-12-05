package cn.edu.csu.loogic.app.calendar

import android.Manifest
import android.app.Application
import android.provider.CalendarContract
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 系统日历写入/删除的 JVM 测试（用 [FakeCalendarProvider] 代替系统日历）。
 *
 * 覆盖：主日历选择与回退、无权限短路、事件字段映射、系统提醒写入、删除转发。
 * 真实系统日历的权限弹窗与写入结果仍需真机。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SystemCalendarGatewayTest {

    private val zoneId = "Asia/Shanghai"
    private lateinit var application: Application
    private lateinit var provider: FakeCalendarProvider
    private lateinit var gateway: SystemCalendarGateway

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        provider = FakeCalendarProvider.install()
        gateway = SystemCalendarGateway(application)
    }

    private fun grantCalendarPermissions() {
        shadowOf(application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
    }

    private fun spec(reminderMinutes: Int = 10): CalendarEventSpec {
        val start = LocalDateTime.of(2026, 11, 21, 15, 0)
            .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()
        return CalendarEventSpec(
            commitmentId = "c-1",
            title = "开会",
            description = "来自「应诺」的承诺",
            startMillis = start,
            endMillis = start + 3_600_000L,
            timeZone = zoneId,
            reminderMinutes = reminderMinutes,
        )
    }

    @Test
    fun `优先返回主日历`() {
        grantCalendarPermissions()
        provider.calendars = mutableListOf(
            FakeCalendarProvider.CalendarRow(1L, primary = false, access = CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR),
            FakeCalendarProvider.CalendarRow(2L, primary = true, access = CalendarContract.Calendars.CAL_ACCESS_OWNER),
        )

        assertEquals(2L, gateway.primaryCalendarId())
    }

    @Test
    fun `没有主日历时回退到第一个可写日历`() {
        grantCalendarPermissions()
        provider.calendars = mutableListOf(
            FakeCalendarProvider.CalendarRow(1L, primary = false, access = CalendarContract.Calendars.CAL_ACCESS_READ),
            FakeCalendarProvider.CalendarRow(2L, primary = false, access = CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR),
        )

        assertEquals(2L, gateway.primaryCalendarId())
    }

    @Test
    fun `没有写权限时不写入也不删除`() {
        provider.calendars = mutableListOf(
            FakeCalendarProvider.CalendarRow(1L, primary = true, access = CalendarContract.Calendars.CAL_ACCESS_OWNER),
        )

        assertNull(gateway.primaryCalendarId())
        assertNull(gateway.insert(spec()))
        assertFalse(gateway.delete(9L))
        assertTrue(provider.insertedEvents.isEmpty())
        assertTrue(provider.insertedReminders.isEmpty())
        assertTrue(provider.deletedEvents.isEmpty())
    }

    @Test
    fun `插入事件写入字段并返回事件 ID`() {
        grantCalendarPermissions()
        provider.nextEventId = 100L
        val spec = spec(reminderMinutes = 15)

        val eventId = gateway.insert(spec)

        assertEquals(100L, eventId)
        assertEquals(1, provider.insertedEvents.size)
        val event = provider.insertedEvents.single()
        assertEquals(1L, event.getAsLong(CalendarContract.Events.CALENDAR_ID))
        assertEquals("开会", event.getAsString(CalendarContract.Events.TITLE))
        assertEquals(spec.startMillis, event.getAsLong(CalendarContract.Events.DTSTART))
        assertEquals(spec.endMillis, event.getAsLong(CalendarContract.Events.DTEND))
        assertEquals(zoneId, event.getAsString(CalendarContract.Events.EVENT_TIMEZONE))
        assertEquals(1, event.getAsInteger(CalendarContract.Events.HAS_ALARM))

        val reminder = provider.insertedReminders.single()
        assertEquals(100L, reminder.getAsLong(CalendarContract.Reminders.EVENT_ID))
        assertEquals(15, reminder.getAsInteger(CalendarContract.Reminders.MINUTES))
    }

    @Test
    fun `提醒分钟为 0 时不写提醒表`() {
        grantCalendarPermissions()

        assertEquals(100L, gateway.insert(spec(reminderMinutes = 0)))

        assertTrue(provider.insertedReminders.isEmpty())
        assertEquals(0, provider.insertedEvents.single().getAsInteger(CalendarContract.Events.HAS_ALARM))
    }

    @Test
    fun `删除事件转发到系统日历`() {
        grantCalendarPermissions()
        provider.deleteResult = 2

        assertTrue(gateway.delete(9L))
        assertEquals(listOf(9L), provider.deletedEvents)
    }
}
