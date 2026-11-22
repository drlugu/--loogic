package cn.edu.csu.loogic.core.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConflictDetectorTest {

    private val detector = ConflictDetector()

    private val base = 1_764_000_000_000L
    private fun at(minutes: Int): Long = base + minutes * 60_000L

    private fun block(
        id: String,
        startMinute: Int,
        endMinute: Int,
        priority: Priority = Priority.NORMAL,
        movable: Boolean = true,
        source: BlockSource = BlockSource.COMMITMENT,
    ) = TimeBlock(
        id = id,
        title = id,
        startMillis = at(startMinute),
        endMillis = at(endMinute),
        priority = priority,
        source = source,
        movable = movable,
    )

    @Test
    fun `空列表与单条事项没有冲突`() {
        assertTrue(detector.detect(emptyList()).isEmpty())
        assertTrue(detector.detect(listOf(block("a", 0, 60))).isEmpty())
    }

    @Test
    fun `首尾相接不算冲突`() {
        val conflicts = detector.detect(
            listOf(block("a", 0, 60), block("b", 60, 120)),
        )
        assertTrue(conflicts.isEmpty())
    }

    @Test
    fun `重叠区间与时长计算正确`() {
        val conflicts = detector.detect(
            listOf(block("a", 0, 60), block("b", 30, 90)),
        )

        val conflict = conflicts.single()
        assertEquals(at(30), conflict.overlapStartMillis)
        assertEquals(at(60), conflict.overlapEndMillis)
        assertEquals(30 * 60_000L, conflict.overlapMillis)
    }

    @Test
    fun `两端都不可改约时判为必须处理`() {
        val conflicts = detector.detect(
            listOf(
                block("a", 0, 60, movable = false, source = BlockSource.FIXED),
                block("b", 30, 90, movable = false, source = BlockSource.FIXED),
            ),
        )
        assertEquals(Severity.CRITICAL, conflicts.single().severity)
    }

    @Test
    fun `高优先级事项的冲突至少是严重`() {
        val conflicts = detector.detect(
            listOf(
                block("a", 0, 60, priority = Priority.HIGH),
                block("b", 45, 90),
            ),
        )
        assertTrue(conflicts.single().severity.weight >= Severity.HIGH.weight)
    }

    @Test
    fun `只是蹭到边沿时不会升级`() {
        // b 只覆盖 a 的最后 5 分钟，不到较短一方（60 分钟）的一半
        val conflicts = detector.detect(
            listOf(block("a", 0, 60), block("b", 55, 120)),
        )
        assertEquals(Severity.MEDIUM, conflicts.single().severity)
    }

    @Test
    fun `覆盖过半会升级`() {
        // 两个 60 分钟的事项重叠 50 分钟，覆盖过半，MEDIUM 升到 HIGH
        val conflicts = detector.detect(
            listOf(block("a", 0, 60), block("b", 10, 70)),
        )
        assertEquals(Severity.HIGH, conflicts.single().severity)
    }

    @Test
    fun `零时长的截止型承诺落在区间内部时冲突`() {
        val deadline = TimeBlock(
            id = "deadline",
            title = "周五前发报告",
            startMillis = at(30),
            endMillis = at(30),
            source = BlockSource.COMMITMENT,
        )
        val conflicts = detector.detect(listOf(block("meeting", 0, 60), deadline))

        assertEquals(1, conflicts.size)
        assertEquals("deadline", conflicts.single().second.id)
    }

    @Test
    fun `零时长的承诺恰好落在区间边界时不算冲突`() {
        val deadline = TimeBlock(
            id = "deadline",
            title = "周五前发报告",
            startMillis = at(60),
            endMillis = at(60),
        )
        assertTrue(detector.detect(listOf(block("meeting", 0, 60), deadline)).isEmpty())
    }

    @Test
    fun `三件互相重叠的事项产生三对冲突`() {
        val conflicts = detector.detect(
            listOf(block("a", 0, 60), block("b", 30, 90), block("c", 45, 120)),
        )
        assertEquals(3, conflicts.size)
    }

    @Test
    fun `结果按严重程度降序且时间稳定`() {
        val conflicts = detector.detect(
            listOf(
                block("low1", 0, 60),
                block("low2", 30, 90),
                block("critical1", 600, 660, priority = Priority.CRITICAL),
                block("critical2", 620, 680, priority = Priority.CRITICAL),
            ),
        )
        assertEquals(2, conflicts.size)
        assertEquals(Severity.CRITICAL, conflicts[0].severity)
        assertEquals(at(620), conflicts[0].overlapStartMillis)
    }

    @Test
    fun `锚点取优先级更高的一方`() {
        val conflicts = detector.detect(
            listOf(
                block("weak", 0, 60, priority = Priority.LOW),
                block("strong", 30, 90, priority = Priority.HIGH),
            ),
        )
        assertEquals("strong", conflicts.single().anchor.id)
    }

    // ---- minOverlapMillis 的边界行为（T1-R2 修复）----

    @Test
    fun `默认阈值下 普通区间与瞬时点都会被报出`() {
        val intervalPair = detector.detect(listOf(block("a", 0, 60), block("b", 55, 120)))
        assertEquals(1, intervalPair.size)

        val instant = TimeBlock("deadline", "截止", at(30), at(30))
        val instantPair = detector.detect(listOf(block("meeting", 0, 60), instant))
        assertEquals(1, instantPair.size)
    }

    @Test
    fun `正数阈值会过滤普通区间的小重叠`() {
        val strict = ConflictDetector(minOverlapMillis = 10 * 60_000L)

        // 只重叠 5 分钟，低于 10 分钟阈值
        val conflicts = strict.detect(listOf(block("a", 0, 60), block("b", 55, 120)))

        assertTrue("小重叠应被阈值过滤", conflicts.isEmpty())
    }

    @Test
    fun `瞬时点冲突不受正数阈值影响`() {
        val strict = ConflictDetector(minOverlapMillis = 30 * 60_000L)
        val instant = TimeBlock("deadline", "截止", at(30), at(30))

        val conflicts = strict.detect(listOf(block("meeting", 0, 60), instant))

        assertEquals("零时长冲突不能被 minOverlapMillis 吞掉", 1, conflicts.size)
        assertEquals("deadline", conflicts.single().second.id)
    }

    @Test
    fun `瞬时点的不冲突边界不因阈值修复而改变`() {
        val strict = ConflictDetector(minOverlapMillis = 30 * 60_000L)
        val atEnd = TimeBlock("deadline", "截止", at(60), at(60))

        assertTrue(strict.detect(listOf(block("meeting", 0, 60), atEnd)).isEmpty())
    }
}
