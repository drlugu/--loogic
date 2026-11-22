package cn.edu.csu.loogic.core.schedule

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescheduleAdvisorTest {

    // 2026-11-22 是周日，因此 day(0) = 2026-11-23 周一
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val monday: LocalDate = LocalDate.of(2026, 11, 23)

    private fun ts(day: Int, hour: Int, minute: Int = 0): Long =
        monday.plusDays(day.toLong()).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun block(
        id: String,
        start: Long,
        end: Long,
        priority: Priority = Priority.NORMAL,
        movable: Boolean = true,
        source: BlockSource = BlockSource.COMMITMENT,
    ) = TimeBlock(
        id = id,
        title = id,
        startMillis = start,
        endMillis = end,
        priority = priority,
        source = source,
        movable = movable,
    )

    private fun advisor(config: AdvisorConfig = AdvisorConfig()) = RescheduleAdvisor(config)

    @Test
    fun `建议的时段不会与已占用时段重叠`() {
        val target = block("报告", ts(0, 10), ts(0, 11))
        val occupied = listOf(target, block("开会", ts(0, 10), ts(0, 11)))

        val suggestions = advisor().suggest(target, occupied, nowMillis = ts(0, 8), zoneId = zone)

        assertTrue(suggestions.isNotEmpty())
        suggestions.forEach { suggestion ->
            assertFalse(
                "候选与占用重叠：${suggestion.startMillis}",
                suggestion.startMillis < ts(0, 11) && ts(0, 10) < suggestion.endMillis,
            )
        }
    }

    @Test
    fun `最多给两个候选且来自不同日期`() {
        val target = block("报告", ts(0, 10), ts(0, 11))
        val occupied = listOf(target, block("开会", ts(0, 10), ts(0, 11)))

        val suggestions = advisor(AdvisorConfig(maxCandidates = 2))
            .suggest(target, occupied, nowMillis = ts(0, 8), zoneId = zone)

        assertEquals(2, suggestions.size)
        val days = suggestions.map { java.time.Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() }
        assertEquals(days.size, days.distinct().size)
    }

    @Test
    fun `优先给同一天里最接近原时段的时间`() {
        // 目标是 30 分钟的一段，被 10:00–10:30 占住；最接近的合法时段是 9:30–10:00
        val target = block("报告", ts(0, 10), ts(0, 10, 30))
        val occupied = listOf(target, block("开会", ts(0, 10), ts(0, 10, 30)))

        val first = advisor().suggest(target, occupied, nowMillis = ts(0, 8), zoneId = zone).first()

        val start = java.time.Instant.ofEpochMilli(first.startMillis).atZone(zone)
        assertEquals(monday, start.toLocalDate())
        assertEquals(9, start.hour)
        assertEquals(30, start.minute)
        assertEquals(30, first.durationMinutes)
    }

    @Test
    fun `候选不短于最小时长`() {
        val target = block("回邮件", ts(0, 10), ts(0, 10, 10))
        val occupied = listOf(target, block("开会", ts(0, 9), ts(0, 12)))

        val suggestion = advisor(AdvisorConfig(minSlotMinutes = 30))
            .suggest(target, occupied, nowMillis = ts(0, 8), zoneId = zone)
            .first()

        assertEquals(30, suggestion.durationMinutes)
    }

    @Test
    fun `当天排满时顺延到次日`() {
        val target = block("报告", ts(0, 10), ts(0, 11))
        val occupied = listOf(target) + (8..21).map { hour ->
            block("占用$hour", ts(0, hour), ts(0, hour + 1), movable = false, source = BlockSource.FIXED)
        }

        val suggestions = advisor(AdvisorConfig(searchDays = 3))
            .suggest(target, occupied, nowMillis = ts(0, 7), zoneId = zone)

        assertTrue(suggestions.isNotEmpty())
        val firstDay = java.time.Instant.ofEpochMilli(suggestions.first().startMillis).atZone(zone).toLocalDate()
        assertEquals(monday.plusDays(1), firstDay)
    }

    @Test
    fun `不会建议已经过去的时段`() {
        val target = block("报告", ts(0, 10), ts(0, 11))
        val occupied = listOf(target, block("开会", ts(0, 10), ts(0, 11)))
        val now = ts(0, 18)

        val suggestions = advisor().suggest(target, occupied, nowMillis = now, zoneId = zone)

        assertTrue(suggestions.isNotEmpty())
        suggestions.forEach { assertTrue(it.endMillis > now) }
    }

    @Test
    fun `开启避开周末后不会给周末候选`() {
        val target = block("报告", ts(5, 10), ts(5, 11)) // 周六
        val occupied = listOf(target, block("开会", ts(5, 10), ts(5, 11)))

        val suggestions = advisor(AdvisorConfig(searchDays = 7, avoidWeekend = true))
            .suggest(target, occupied, nowMillis = ts(5, 8), zoneId = zone)

        assertTrue(suggestions.isNotEmpty())
        suggestions.forEach { suggestion ->
            val day = java.time.Instant.ofEpochMilli(suggestion.startMillis).atZone(zone).dayOfWeek
            assertFalse("不应给周末：$day", day == java.time.DayOfWeek.SATURDAY || day == java.time.DayOfWeek.SUNDAY)
        }
    }

    @Test
    fun `候选始终落在配置的可安排时间内`() {
        val config = AdvisorConfig(dayStartHour = 9, dayEndHour = 18)
        val target = block("报告", ts(0, 10), ts(0, 11))
        val occupied = listOf(target, block("开会", ts(0, 10), ts(0, 11)))

        val suggestions = advisor(config).suggest(target, occupied, nowMillis = ts(0, 8), zoneId = zone)

        suggestions.forEach { suggestion ->
            val start = java.time.Instant.ofEpochMilli(suggestion.startMillis).atZone(zone)
            val end = java.time.Instant.ofEpochMilli(suggestion.endMillis).atZone(zone)
            assertTrue(start.hour >= 9)
            assertTrue(end.hour <= 18)
        }
    }

    @Test
    fun `两侧都可动时移动优先级更低的一侧`() {
        val weak = block("低优先", ts(0, 10), ts(0, 11), priority = Priority.LOW)
        val strong = block("高优先", ts(0, 10, 30), ts(0, 11, 30), priority = Priority.HIGH)
        val conflict = ConflictDetector().detect(listOf(weak, strong)).single()

        assertEquals(weak, advisor().movableSideOf(conflict))
    }

    @Test
    fun `只有一侧可动时移动那一侧`() {
        val movable = block("可动", ts(0, 10), ts(0, 11))
        val fixed = block("固定", ts(0, 10, 30), ts(0, 11, 30), movable = false, source = BlockSource.FIXED)
        val conflict = ConflictDetector().detect(listOf(movable, fixed)).single()

        assertEquals(movable, advisor().movableSideOf(conflict))
    }

    @Test
    fun `两侧都不可动时返回空`() {
        val a = block("a", ts(0, 10), ts(0, 11), movable = false, source = BlockSource.FIXED)
        val b = block("b", ts(0, 10, 30), ts(0, 11, 30), movable = false, source = BlockSource.FIXED)
        val conflict = ConflictDetector().detect(listOf(a, b)).single()

        assertEquals(null, advisor().movableSideOf(conflict))
    }
}
