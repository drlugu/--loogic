package cn.edu.csu.loogic.app.ui

import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import org.junit.Assert.assertEquals
import org.junit.Test

/** 提醒通知 → 日历列表定位：命中、未命中、无目标三种情况。 */
class CalendarLocatorTest {

    private fun event(id: String, start: Long): CalendarEventSpec = CalendarEventSpec(
        commitmentId = id,
        title = "会议 $id",
        description = "",
        startMillis = start,
        endMillis = start + 3_600_000L,
        timeZone = "Asia/Shanghai",
    )

    private val events = listOf(event("a", 1_000L), event("b", 2_000L), event("c", 3_000L))

    @Test
    fun `命中目标承诺返回下标`() {
        assertEquals(1, CalendarLocator.indexOf(events, "b"))
    }

    @Test
    fun `目标不在列表中返回负一`() {
        assertEquals(-1, CalendarLocator.indexOf(events, "not-exist"))
    }

    @Test
    fun `没有目标时返回负一`() {
        assertEquals(-1, CalendarLocator.indexOf(events, null))
    }
}
