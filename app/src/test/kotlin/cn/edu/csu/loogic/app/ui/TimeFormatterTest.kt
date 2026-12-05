package cn.edu.csu.loogic.app.ui

import android.content.Context
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import cn.edu.csu.loogic.core.commitment.TimeExpr
import cn.edu.csu.loogic.core.commitment.TimePrecision
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 时间展示口径：同一时间在界面上只有一种写法；占位/模糊文案来自 strings.xml。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimeFormatterTest {

    private lateinit var context: Context
    private val zoneId = "Asia/Shanghai"
    private val zone = ZoneId.of(zoneId)
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0).atZone(zone).toInstant().toEpochMilli()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun at(m: Int, d: Int, h: Int, min: Int = 0): Long =
        LocalDateTime.of(2026, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `窗口显示起止`() {
        val time = TimeExpr.window("明天9点到11点", base, at(11, 21, 9), at(11, 21, 11), TimePrecision.HOUR, zoneId)

        assertEquals("11-21 09:00 — 11-21 11:00", TimeFormatter.describe(context, time))
    }

    @Test
    fun `整天窗口显示日期与全天`() {
        val time = TimeExpr.window("明天", base, at(11, 21, 0), at(11, 22, 0), TimePrecision.DAY, zoneId)

        assertTrue(TimeFormatter.describe(context, time).contains("全天"))
    }

    @Test
    fun `点事件显示单个时刻`() {
        val time = TimeExpr.instant("11月21日 09:00", base, at(11, 21, 9), zoneId)

        assertEquals("11-21 09:00", TimeFormatter.describe(context, time))
    }

    @Test
    fun `模糊时间显示原文`() {
        val time = TimeExpr.vague("尽快", base, zoneId)

        assertEquals("时间不确定：尽快", TimeFormatter.describe(context, time))
    }

    @Test
    fun `缺失时间显示待补充`() {
        assertEquals("时间待补充", TimeFormatter.describe(context, null))
    }

    @Test
    fun `日历事件全天区间显示日期与全天`() {
        val spec = CalendarEventSpec(
            commitmentId = "c-all-day",
            title = "明天开会",
            description = "",
            startMillis = at(11, 21, 0),
            endMillis = at(11, 22, 0),
            timeZone = zoneId,
        )

        assertEquals("11-21 全天", TimeFormatter.describeCalendarEvent(context, spec))
    }

    @Test
    fun `日历事件跨天全天区间显示日期范围`() {
        val spec = CalendarEventSpec(
            commitmentId = "c-multi-day",
            title = "出差",
            description = "",
            startMillis = at(11, 21, 0),
            endMillis = at(11, 24, 0),
            timeZone = zoneId,
        )

        assertEquals("11-21 — 11-23 全天", TimeFormatter.describeCalendarEvent(context, spec))
    }

    @Test
    fun `日历事件普通时段仍显示起止时刻`() {
        val spec = CalendarEventSpec(
            commitmentId = "c-window",
            title = "开会",
            description = "",
            startMillis = at(11, 21, 9),
            endMillis = at(11, 21, 11),
            timeZone = zoneId,
        )

        assertEquals("11-21 09:00 — 11-21 11:00", TimeFormatter.describeCalendarEvent(context, spec))
    }
}
