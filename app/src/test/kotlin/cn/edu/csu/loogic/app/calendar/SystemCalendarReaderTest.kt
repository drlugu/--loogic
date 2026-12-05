package cn.edu.csu.loogic.app.calendar

import android.Manifest
import android.app.Application
import cn.edu.csu.loogic.core.schedule.BlockSource
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
 * 系统日历读取（CalendarContract.Instances）的 JVM 测试。
 *
 * 用 [FakeCalendarProvider] 验证：投影顺序、全天事件时区还原、零时长过滤、
 * 时区提供者动态生效、无权限短路。真实 Provider 的 RRULE 行为仍需真机。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SystemCalendarReaderTest {

    private val zoneId = "Asia/Shanghai"
    private lateinit var application: Application
    private lateinit var provider: FakeCalendarProvider

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        provider = FakeCalendarProvider.install()
    }

    private fun grantCalendarPermissions() {
        shadowOf(application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
    }

    @Test
    fun `定时事件原毫秒透传 全天事件还原到本地零点 零时长事件被忽略`() {
        grantCalendarPermissions()
        val timedStart = at(21, 15)
        provider.instances = mutableListOf(
            FakeCalendarProvider.InstanceRow(1L, "开会", timedStart, timedStart + 3_600_000L, allDay = false),
            FakeCalendarProvider.InstanceRow(
                2L,
                "全天活动",
                utcMidnight(LocalDate.of(2026, 11, 21)),
                utcMidnight(LocalDate.of(2026, 11, 22)),
                allDay = true,
            ),
            FakeCalendarProvider.InstanceRow(3L, "零时长", timedStart, timedStart, allDay = false),
            FakeCalendarProvider.InstanceRow(4L, null, timedStart, timedStart + 1_800_000L, allDay = false),
        )

        val blocks = SystemCalendarReader(application) { zoneId }
            .eventsBetween(at(21, 0), at(21, 23))

        assertEquals(3, blocks.size)

        val timed = blocks.first { it.id.startsWith("sys:1:") }
        assertEquals(timedStart, timed.startMillis)
        assertEquals(timedStart + 3_600_000L, timed.endMillis)
        assertEquals(BlockSource.CALENDAR, timed.source)
        assertFalse(timed.movable)

        val allDay = blocks.first { it.id.startsWith("sys:2:") }
        assertEquals(localMidnight(LocalDate.of(2026, 11, 21)), allDay.startMillis)
        assertEquals(localMidnight(LocalDate.of(2026, 11, 22)), allDay.endMillis)

        // 标题为 null 时降级为占位文案，不丢弃事件
        assertEquals("已有日程", blocks.first { it.id.startsWith("sys:4:") }.title)
    }

    @Test
    fun `时区提供者在每次查询时生效`() {
        grantCalendarPermissions()
        provider.instances = mutableListOf(
            FakeCalendarProvider.InstanceRow(
                2L,
                "全天",
                utcMidnight(LocalDate.of(2026, 11, 21)),
                utcMidnight(LocalDate.of(2026, 11, 22)),
                allDay = true,
            ),
        )
        var zone = "Asia/Shanghai"
        val reader = SystemCalendarReader(application) { zone }

        val shanghai = reader.eventsBetween(at(21, 0), at(21, 23)).single().startMillis
        assertEquals(localMidnight(LocalDate.of(2026, 11, 21), "Asia/Shanghai"), shanghai)

        zone = "America/New_York"
        val newYork = reader.eventsBetween(at(21, 0), at(21, 23)).single().startMillis
        assertEquals(localMidnight(LocalDate.of(2026, 11, 21), "America/New_York"), newYork)
        assertNotEquals(shanghai, newYork)
    }

    @Test
    fun `Instances 查询携带请求起止毫秒`() {
        grantCalendarPermissions()
        val begin = at(21, 0)
        val end = at(21, 23)

        SystemCalendarReader(application) { zoneId }.eventsBetween(begin, end)

        val segments = requireNotNull(provider.lastQueryUri).pathSegments
        assertEquals("instances", segments[0])
        assertEquals(begin.toString(), segments[segments.size - 2])
        assertEquals(end.toString(), segments[segments.size - 1])
    }

    @Test
    fun `没有日历权限时不查询并返回空列表`() {
        provider.instances = mutableListOf(
            FakeCalendarProvider.InstanceRow(1L, "开会", at(21, 15), at(21, 16), allDay = false),
        )

        val blocks = SystemCalendarReader(application) { zoneId }.eventsBetween(at(21, 0), at(21, 23))

        assertTrue(blocks.isEmpty())
        assertNull(provider.lastQueryUri)
    }

    private fun at(day: Int, hour: Int): Long =
        LocalDateTime.of(2026, 11, day, hour, 0)
            .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun utcMidnight(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun localMidnight(date: LocalDate, zone: String = zoneId): Long =
        date.atStartOfDay(ZoneId.of(zone)).toInstant().toEpochMilli()
}
