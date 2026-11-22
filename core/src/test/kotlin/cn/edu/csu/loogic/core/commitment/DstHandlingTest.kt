package cn.edu.csu.loogic.core.commitment

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 夏令时的两种边界：不存在的本地时刻、出现两次的本地时刻。
 *
 * 原则：**不静默顺延，也不静默任选**。
 */
class DstHandlingTest {

    private val normalizer: TimeNormalizer = DateTimeRuleNormalizer()
    private val newYork: ZoneId = ZoneId.of("America/New_York")
    private val base: Long = LocalDateTime.of(2026, 1, 15, 12, 0)
        .atZone(newYork)
        .toInstant()
        .toEpochMilli()

    @Test
    fun `夏令时缺口返回 DST_GAP 且不顺延`() {
        val gapMoment = LocalDateTime.of(2026, 3, 8, 2, 30)
        assertTrue(
            "测试前提：2026-03-08 02:30 在 America/New_York 不存在",
            newYork.rules.getValidOffsets(gapMoment).isEmpty(),
        )

        val result = normalizer.parse("2026年3月8日 02:30", base, newYork.id)

        assertEquals(ParseReason.DST_GAP, result.reason)
        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertNull("不得静默顺延出时间", result.expr.startMillis)
        assertTrue(result.needsConfirmation)
    }

    @Test
    fun `夏令时重复时刻要求确认 并给出两个候选`() {
        val overlapMoment = LocalDateTime.of(2026, 11, 1, 1, 30)
        assertTrue(
            "测试前提：2026-11-01 01:30 在 America/New_York 出现两次",
            newYork.rules.getValidOffsets(overlapMoment).size == 2,
        )

        val result = normalizer.parse("2026年11月1日 01:30", base, newYork.id)

        assertEquals(ParseReason.DST_OVERLAP, result.reason)
        assertTrue("必须要求用户确认", result.needsConfirmation)

        val earlier = overlapMoment.atZone(newYork).toInstant().toEpochMilli()
        assertEquals("主结果取较早的偏移量", earlier, result.expr.startMillis)

        assertEquals("必须给出另一个候选，让用户真正能选", 1, result.alternatives.size)
        val alternative = result.alternatives.first()
        assertTrue("候选是较晚的那个时刻", (alternative.startMillis ?: 0L) > earlier)
        assertEquals(result.expr.baseMillis, alternative.baseMillis)
        assertEquals(result.expr.parseZoneId, alternative.parseZoneId)
    }

    @Test
    fun `普通日期不受夏令时影响`() {
        val result = normalizer.parse("2026年7月1日 09:00", base, newYork.id)

        assertNull(result.reason)
        assertEquals(
            LocalDateTime.of(2026, 7, 1, 9, 0).atZone(newYork).toInstant().toEpochMilli(),
            result.expr.startMillis,
        )
    }

    // ---- 区间端点的三种重叠组合 ----

    @Test
    fun `区间起点落在重复时刻 候选只移动起点`() {
        // 01:30 落在回拨区间内，03:00 正常
        val result = normalizer.parse("2026年11月1日 01:30-03:00", base, newYork.id)

        assertEquals(ParseReason.DST_OVERLAP, result.reason)
        assertEquals(1, result.alternatives.size)

        val alternative = result.alternatives.first()
        assertTrue("候选起点必须更晚", (alternative.startMillis ?: 0L) > (result.expr.startMillis ?: 0L))
        assertEquals("终点不变", result.expr.endMillis, alternative.endMillis)
    }

    @Test
    fun `区间终点落在重复时刻 候选只移动终点`() {
        // 00:30 正常，01:30 落在回拨区间内
        val result = normalizer.parse("2026年11月1日 00:30-01:30", base, newYork.id)

        assertEquals(ParseReason.DST_OVERLAP, result.reason)
        assertEquals(1, result.alternatives.size)

        val alternative = result.alternatives.first()
        assertEquals("起点不变", result.expr.startMillis, alternative.startMillis)
        assertTrue("候选终点必须更晚", (alternative.endMillis ?: 0L) > (result.expr.endMillis ?: 0L))
    }

    @Test
    fun `区间两端都落在重复时刻 候选整体平移且时长不变`() {
        // 01:10 与 01:50 都落在回拨区间内
        val result = normalizer.parse("2026年11月1日 01:10-01:50", base, newYork.id)

        assertEquals(ParseReason.DST_OVERLAP, result.reason)
        assertEquals(1, result.alternatives.size)

        val alternative = result.alternatives.first()
        assertTrue("候选起点更晚", (alternative.startMillis ?: 0L) > (result.expr.startMillis ?: 0L))
        assertTrue("候选终点更晚", (alternative.endMillis ?: 0L) > (result.expr.endMillis ?: 0L))
        assertEquals(
            "两端同时平移时，时长必须保持不变（不能只替换一个端点）",
            result.expr.durationMillis,
            alternative.durationMillis,
        )
        assertEquals(result.expr.parseZoneId, alternative.parseZoneId)
        assertEquals(result.expr.baseMillis, alternative.baseMillis)
    }
}
