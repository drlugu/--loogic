package cn.edu.csu.loogic.core.schedule

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `TimeBlock.overlaps()` 的遗留行为记录。
 *
 * 它已标记 `@Deprecated`：只做左闭右开的**占位判定**，不处理瞬时点冲突语义。
 * 这里把两种行为的差异写成测试，避免以后有人又拿它做冲突结论。
 */
@Suppress("DEPRECATION")
class TimeBlockOverlapsTest {

    private val base = 1_764_000_000_000L
    private fun at(minutes: Int): Long = base + minutes * 60_000L

    private fun block(id: String, startMinute: Int, endMinute: Int) =
        TimeBlock(id = id, title = id, startMillis = at(startMinute), endMillis = at(endMinute))

    @Test
    fun `普通相邻区间不重叠`() {
        val a = block("a", 0, 60)
        val b = block("b", 60, 120)

        assertFalse(a.overlaps(b))
        assertFalse(a.overlaps(b.startMillis, b.endMillis))
    }

    @Test
    fun `普通区间重叠时返回真`() {
        val a = block("a", 0, 60)
        val b = block("b", 30, 90)

        assertTrue(a.overlaps(b))
        assertTrue(a.overlaps(b.startMillis, b.endMillis))
    }

    @Test
    fun `瞬时点落在区间内部时 overlaps 能识别`() {
        val meeting = block("meeting", 0, 60)
        val point = TimeBlock("deadline", "截止", at(30), at(30))

        assertTrue(meeting.overlaps(point.startMillis, point.startMillis))
    }

    @Test
    fun `瞬时点落在区间起点时 两者结论一致 都不算冲突`() {
        val meeting = block("meeting", 0, 60)
        val point = TimeBlock("deadline", "截止", at(0), at(0))

        // 扫描线先执行 `active.removeAll { it.endMillis <= block.startMillis }`，
        // 零时长块的 end 等于会议 start，因此先被移除；净效果是"严格落在内部才算冲突"。
        assertFalse(meeting.overlaps(point.startMillis, point.startMillis))
        assertTrue(ConflictDetector().detect(listOf(meeting, point)).isEmpty())
    }

    /**
     * 一致性矩阵：当前 `overlaps()` 与 `ConflictDetector` 在所有边界上结论相同。
     *
     * 这个测试的作用不是"证明 overlaps 可以用于冲突"，而是**把当前的巧合等价固定下来**：
     * 一旦将来 M3 调整了瞬时分支或清理顺序，两者会分叉，这里会先失败。
     */
    @Test
    fun `overlaps 与检测器在当前边界上结论一致`() {
        val meeting = block("meeting", 0, 60)
        val other = block("other", 30, 90)
        val adjacent = block("adjacent", 60, 120)
        val points = listOf(
            TimeBlock("p-start", "起点", at(0), at(0)),
            TimeBlock("p-inside", "内部", at(30), at(30)),
            TimeBlock("p-end", "终点", at(60), at(60)),
            TimeBlock("p-outside", "外部", at(120), at(120)),
        )

        val pairs = listOf(meeting to other, meeting to adjacent, other to meeting)
        pairs.forEach { (a, b) ->
            val legacy = a.overlaps(b)
            val detected = ConflictDetector().detect(listOf(a, b)).isNotEmpty()
            org.junit.Assert.assertEquals("区间对 ${a.id}/${b.id}", legacy, detected)
        }

        points.forEach { point ->
            val legacy = meeting.overlaps(point.startMillis, point.startMillis)
            val detected = ConflictDetector().detect(listOf(meeting, point)).isNotEmpty()
            org.junit.Assert.assertEquals("点 ${point.id}", legacy, detected)
        }
    }
}
