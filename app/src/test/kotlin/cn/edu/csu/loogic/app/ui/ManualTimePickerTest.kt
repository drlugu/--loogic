package cn.edu.csu.loogic.app.ui

import cn.edu.csu.loogic.core.commitment.ManualTimeEdit
import cn.edu.csu.loogic.core.commitment.TimePrecision
import java.time.Instant
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * 手动改时间的时区语义（T-84）：墙钟时间、「全天」吸附都按解析时区解释，
 * 与卡片展示（TimeFormatter 同样用 parseZoneId）保持一致。
 */
class ManualTimePickerTest {

    private val originalDefault: TimeZone = TimeZone.getDefault()

    @After
    fun tearDown() {
        TimeZone.setDefault(originalDefault)
    }

    @Test
    fun `按解析时区的墙钟时间换算而非设备时区`() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        // 采集页把解析时区覆盖为 UTC 后，选 2026-08-01 15:00 应得到 15:00Z（而不是设备时区的 15:00）
        val millis = ManualTimePicker.pickedMillis("UTC", 2026, 7, 1, 15, 0)

        assertEquals(Instant.parse("2026-08-01T15:00:00Z").toEpochMilli(), millis)
        val wall = ManualTimePicker.wallClock("UTC", millis)
        assertEquals(15, wall.hour)
        assertEquals(0, wall.minute)
        // 同一毫秒在设备时区（+8）是 23:00：证明换算确实使用传入的解析时区
        assertEquals(23, ManualTimePicker.wallClock("Asia/Shanghai", millis).hour)
    }

    @Test
    fun `全天吸附到当地零点而不是选中时刻加二十四小时`() {
        val picked = ManualTimePicker.pickedMillis("Asia/Shanghai", 2026, 7, 1, 15, 0)

        val window = ManualTimePicker.dayWindow("Asia/Shanghai", picked)

        assertEquals(Instant.parse("2026-07-31T16:00:00Z").toEpochMilli(), window.startMillis)
        assertEquals(Instant.parse("2026-08-01T16:00:00Z").toEpochMilli(), window.endMillis)
        val time = ManualTimeEdit.window("手动修改", picked, window.startMillis, window.endMillis, "Asia/Shanghai")
        assertNotNull(time)
        assertEquals("当地自然日应记为 DAY 精度，而不是 15:00—次日 15:00", TimePrecision.DAY, time!!.precision)
        assertEquals(window.startMillis, time.startMillis)
        assertEquals(window.endMillis, time.endMillis)
    }

    @Test
    fun `夏令时切换日的全天区间按当地日历为23小时`() {
        // 2026-03-08 美东进入夏令时：当地这一天只有 23 小时，但仍应是一个"全天"
        val anchor = Instant.parse("2026-03-08T17:00:00Z").toEpochMilli()

        val window = ManualTimePicker.dayWindow("America/New_York", anchor)

        assertEquals(23L * 60L * 60L * 1000L, window.endMillis - window.startMillis)
        val time = ManualTimeEdit.window("手动修改", anchor, window.startMillis, window.endMillis, "America/New_York")
        assertNotNull(time)
        assertEquals(TimePrecision.DAY, time!!.precision)
    }

    @Test
    fun `非全天时长仍按绝对偏移计算并保持 HOUR 精度`() {
        val start = ManualTimePicker.pickedMillis("Asia/Shanghai", 2026, 7, 1, 15, 0)

        val time = ManualTimeEdit.window("手动修改", start, start, start + 90 * 60_000L, "Asia/Shanghai")

        assertNotNull(time)
        assertEquals(TimePrecision.HOUR, time!!.precision)
        assertEquals(start + 90 * 60_000L, time.endMillis)
    }
}
