package cn.edu.csu.loogic.core.commitment.assembly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 区间契约：UTF-16 半开区间，相邻不算重叠，空区间合法但由使用方决定是否允许。 */
class TextSpanTest {

    @Test
    fun `半开区间切片不包含终点`() {
        val span = TextSpan(0, 2)

        assertEquals("ab", span.slice("abcd"))
        assertEquals(2, span.length)
    }

    @Test
    fun `相邻区间不算重叠`() {
        val left = TextSpan(0, 3)
        val right = TextSpan(3, 6)

        assertFalse(left.overlaps(right))
        assertTrue(left.isAdjacentTo(right))
        assertTrue(right.isAdjacentTo(left))
    }

    @Test
    fun `重叠区间会被识别`() {
        val left = TextSpan(0, 3)
        val right = TextSpan(2, 5)

        assertTrue(left.overlaps(right))
        assertTrue(right.overlaps(left))
        assertFalse(left.isAdjacentTo(right))
    }

    @Test
    fun `空区间合法且切片为空串`() {
        val empty = TextSpan(2, 2)

        assertTrue(empty.isEmpty)
        assertEquals("", empty.slice("abcd"))
        assertEquals(0, empty.length)
    }

    @Test
    fun `包含判断使用半开语义`() {
        val span = TextSpan(1, 3)

        assertTrue(1 in span)
        assertTrue(2 in span)
        assertFalse(3 in span)
        assertFalse(0 in span)
    }

    @Test
    fun `非法区间在构造时被拒绝`() {
        assertThrows(IllegalArgumentException::class.java) { TextSpan(-1, 3) }
        assertThrows(IllegalArgumentException::class.java) { TextSpan(5, 3) }
    }

    @Test
    fun `区间可按位置排序`() {
        val spans = listOf(TextSpan(3, 5), TextSpan(0, 2), TextSpan(0, 1)).sorted()

        assertEquals(listOf(TextSpan(0, 1), TextSpan(0, 2), TextSpan(3, 5)), spans)
    }

    @Test
    fun `Emoji 使用 UTF-16 偏移`() {
        val text = "😀ab"
        // 😀 占 2 个 UTF-16 code unit
        val span = TextSpan(2, 4)

        assertEquals("ab", span.slice(text))
        assertEquals(2, text.indexOf("ab"))
    }
}
