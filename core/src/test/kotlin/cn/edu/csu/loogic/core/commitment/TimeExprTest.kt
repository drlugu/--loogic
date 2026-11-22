package cn.edu.csu.loogic.core.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeExprTest {

    private val base = CommitmentFixtures.MESSAGE_AT
    private val zone = "Asia/Shanghai"
    private val day = 86_400_000L

    // ---- 构造约束 ----

    @Test
    fun `模糊时间不允许带具体日期`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            TimeExpr(
                raw = "尽快",
                baseMillis = base,
                parseZoneId = zone,
                precision = TimePrecision.VAGUE,
                startMillis = base + day,
                endMillis = base + day,
            )
        }
        assertTrue(error.message!!.contains("模糊时间不得生成具体日期"))
    }

    @Test
    fun `模糊时间不能声称是截止`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr(
                raw = "尽快",
                baseMillis = base,
                parseZoneId = zone,
                precision = TimePrecision.VAGUE,
                isDeadline = true,
            )
        }
    }

    @Test
    fun `非模糊时间必须给出完整区间`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr(
                raw = "下周三",
                baseMillis = base,
                parseZoneId = zone,
                precision = TimePrecision.DAY,
                startMillis = base + day,
                endMillis = null,
            )
        }
    }

    @Test
    fun `结束时间不能早于开始时间`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr(
                raw = "下周一到周三",
                baseMillis = base,
                parseZoneId = zone,
                precision = TimePrecision.RANGE,
                startMillis = base + 3 * day,
                endMillis = base + day,
            )
        }
    }

    @Test
    fun `必须保留原始时间表达`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr(raw = "   ", baseMillis = base, parseZoneId = zone, precision = TimePrecision.VAGUE)
        }
    }

    @Test
    fun `时间基准必须是有效时间戳`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr(raw = "明天", baseMillis = 0L, parseZoneId = zone, precision = TimePrecision.VAGUE)
        }
    }

    @Test
    fun `必须记录解析时区 且不允许无效时区`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr.vague(raw = "尽快", baseMillis = base, parseZoneId = "  ")
        }
        // 不存在的时区不得静默回退
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr.vague(raw = "尽快", baseMillis = base, parseZoneId = "Mars/Olympus")
        }
        // 偏移量不是 IANA 区域 ID
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr.vague(raw = "尽快", baseMillis = base, parseZoneId = "+08:00")
        }
    }

    @Test
    fun `解析时区被原样记录`() {
        val time = TimeExpr.vague(raw = "尽快", baseMillis = base, parseZoneId = "Europe/Berlin")
        assertEquals("Europe/Berlin", time.parseZoneId)
    }

    // ---- 形状：点 / 窗口 ----

    @Test
    fun `精确截止合法且为点`() {
        val deadline = TimeExpr.deadlineAt(
            raw = "周五前",
            baseMillis = base,
            atMillis = base + day,
            parseZoneId = zone,
        )

        assertTrue(deadline.isDeadline)
        assertTrue(deadline.isPoint)
        assertTrue(deadline.hasResolvedWindow)
        assertEquals(0L, deadline.durationMillis)
        assertEquals(base + day, deadline.deadlineMillis)
        assertFalse("截止不占用时间", deadline.occupiesTime)
        assertEquals(TimePrecision.INSTANT, deadline.precision)
    }

    @Test
    fun `截止窗口合法且为窗口`() {
        val deadline = TimeExpr.deadlineWindow(
            raw = "这周内必须交",
            baseMillis = base,
            startMillis = base,
            endMillis = base + 5 * day,
            parseZoneId = zone,
        )

        assertTrue(deadline.isDeadline)
        assertFalse(deadline.isPoint)
        assertEquals(TimePrecision.RANGE, deadline.precision)
        assertEquals("截止时刻取窗口右边界", base + 5 * day, deadline.deadlineMillis)
        assertFalse("截止窗口不占用时间", deadline.occupiesTime)
        assertEquals(5 * day, deadline.durationMillis)
    }

    @Test
    fun `截止只允许精确时刻或截止窗口`() {
        // DAY 粒度不能直接标成截止（应改用 deadlineAt 或 deadlineWindow）
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr(
                raw = "周五",
                baseMillis = base,
                parseZoneId = zone,
                precision = TimePrecision.DAY,
                startMillis = base,
                endMillis = base + day,
                isDeadline = true,
            )
        }
    }

    @Test
    fun `RANGE 必须跨出长度`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeExpr.window(
                raw = "这个周末",
                baseMillis = base,
                startMillis = base,
                endMillis = base,
                precision = TimePrecision.RANGE,
                parseZoneId = zone,
            )
        }
    }

    @Test
    fun `普通窗口占用时间`() {
        val window = TimeExpr.window("明天上午", base, base, base + 4 * 60 * 60_000L, TimePrecision.HALF_DAY, zone)

        assertFalse(window.isDeadline)
        assertFalse(window.isPoint)
        assertTrue(window.occupiesTime)
        assertNull("非截止没有截止时刻", window.deadlineMillis)
    }

    @Test
    fun `固定时刻占用一个零时长点`() {
        val instant = TimeExpr.instant("周五 15 点见", base, base + day, zone)

        assertFalse(instant.isDeadline)
        assertTrue(instant.isPoint)
        assertTrue(instant.occupiesTime)
        assertNull(instant.deadlineMillis)
    }

    // ---- 工厂 ----

    @Test
    fun `vague 工厂只保留原文不造日期`() {
        val time = TimeExpr.vague(raw = "尽快", baseMillis = base, parseZoneId = zone)

        assertEquals(TimePrecision.VAGUE, time.precision)
        assertNull(time.startMillis)
        assertNull(time.endMillis)
        assertFalse(time.hasResolvedWindow)
        assertFalse(time.occupiesTime)
        assertNull(time.deadlineMillis)
        assertTrue(time.needsUserInput)
        assertEquals("尽快", time.raw)
    }

    @Test
    fun `window 工厂保留区间与精度`() {
        val start = base + day
        val end = base + 2 * day
        val time = TimeExpr.window("这个周末", base, start, end, TimePrecision.RANGE, zone)

        assertEquals(TimePrecision.RANGE, time.precision)
        assertEquals(start, time.startMillis)
        assertEquals(end, time.endMillis)
        assertEquals(day, time.durationMillis)
        assertFalse(time.needsUserInput)
    }

    @Test
    fun `dayWindow 给出整天左闭右开窗口`() {
        val dayStart = base + day
        val window = TimeExpr.dayWindow("周五交报告", base, dayStart, zone)

        assertEquals(TimePrecision.DAY, window.precision)
        assertEquals(dayStart, window.startMillis)
        assertEquals(dayStart + day, window.endMillis)
        assertFalse(window.isDeadline)
        assertFalse(window.isPoint)
        assertTrue(window.occupiesTime)
    }

    @Test
    fun `精度语义 只有模糊不需要已解析窗口`() {
        TimePrecision.entries.forEach { precision ->
            assertEquals(
                "精度 $precision 的 requiresResolvedWindow 不符",
                precision != TimePrecision.VAGUE,
                precision.requiresResolvedWindow,
            )
        }
    }
}
