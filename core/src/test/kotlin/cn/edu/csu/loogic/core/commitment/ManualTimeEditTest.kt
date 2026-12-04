package cn.edu.csu.loogic.core.commitment

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 手动改时间的构造规则：非法时间拒绝、精度按时长选择。 */
class ManualTimeEditTest {

    private val zoneId = "Asia/Shanghai"
    private val base: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun at(day: Int, hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(2026, 11, day, hour, minute).atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    @Test
    fun `短时段按小时精度`() {
        val expr = ManualTimeEdit.window("手动修改", base, at(21, 9), at(21, 11), zoneId)

        requireNotNull(expr)
        assertEquals(TimePrecision.HOUR, expr.precision)
        assertEquals(at(21, 9), expr.startMillis)
        assertEquals(at(21, 11), expr.endMillis)
        assertEquals(base, expr.baseMillis)
        assertEquals(zoneId, expr.parseZoneId)
        assertEquals(false, expr.isDeadline)
    }

    @Test
    fun `满二十四小时按整天精度`() {
        val expr = ManualTimeEdit.window("手动修改", base, at(21, 0), at(22, 0), zoneId)

        requireNotNull(expr)
        assertEquals(TimePrecision.DAY, expr.precision)
        assertEquals(ManualTimeEdit.DAY_MILLIS, expr.durationMillis)
    }

    @Test
    fun `结束不晚于开始一律拒绝`() {
        assertNull("相等应拒绝", ManualTimeEdit.window("x", base, at(21, 9), at(21, 9), zoneId))
        assertNull("倒置应拒绝", ManualTimeEdit.window("x", base, at(21, 11), at(21, 9), zoneId))
    }
}
