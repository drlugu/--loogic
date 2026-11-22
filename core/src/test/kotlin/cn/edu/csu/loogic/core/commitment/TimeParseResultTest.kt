package cn.edu.csu.loogic.core.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 结果对象自身的约束：置信度范围、确认与原因的一致性、候选一致性。 */
class TimeParseResultTest {

    private val base = CommitmentFixtures.MESSAGE_AT
    private val zone = "Asia/Shanghai"

    private fun vague(reason: ParseReason = ParseReason.UNBOUNDED) = TimeExpr.vague("尽快", base, zone)

    private fun resolved() = TimeExpr.deadlineAt("周五前", base, base + CommitmentFixtures.DAY, zone)

    @Test
    fun `置信度边界合法`() {
        val zero = TimeParseResult(vague(), needsConfirmation = true, confidence = 0f, reason = ParseReason.UNBOUNDED)
        val one = TimeParseResult(resolved(), needsConfirmation = false, confidence = 1f, reason = null)

        assertEquals(0f, zero.confidence, 0.0001f)
        assertEquals(1f, one.confidence, 0.0001f)
    }

    @Test
    fun `置信度越界被拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeParseResult(vague(), needsConfirmation = true, confidence = 1.5f, reason = ParseReason.UNBOUNDED)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TimeParseResult(vague(), needsConfirmation = true, confidence = -0.1f, reason = ParseReason.UNBOUNDED)
        }
    }

    @Test
    fun `需要确认但未说明原因被拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeParseResult(resolved(), needsConfirmation = true, confidence = 0.8f, reason = null)
        }
    }

    @Test
    fun `模糊结果必须标记需要确认`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeParseResult(vague(), needsConfirmation = false, confidence = 0f, reason = ParseReason.UNBOUNDED)
        }
    }

    @Test
    fun `模糊结果必须说明原因`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeParseResult(vague(), needsConfirmation = true, confidence = 0f, reason = null)
        }
    }

    @Test
    fun `已解析结果可以不需要确认`() {
        val result = TimeParseResult(resolved(), needsConfirmation = false, confidence = 0.92f, reason = null)

        assertFalse(result.needsConfirmation)
        assertFalse(result.hasAlternatives)
    }

    @Test
    fun `候选必须与主结果同基准`() {
        val alternative = TimeExpr.vague("下周三", base + CommitmentFixtures.DAY, zone)

        assertThrows(IllegalArgumentException::class.java) {
            TimeParseResult(
                expr = resolved(),
                needsConfirmation = false,
                confidence = 0.9f,
                reason = null,
                alternatives = listOf(alternative),
            )
        }
    }

    @Test
    fun `候选必须与主结果同时区`() {
        val alternative = TimeExpr.vague("下周三", base, "Europe/Berlin")

        assertThrows(IllegalArgumentException::class.java) {
            TimeParseResult(
                expr = resolved(),
                needsConfirmation = false,
                confidence = 0.9f,
                reason = null,
                alternatives = listOf(alternative),
            )
        }
    }

    @Test
    fun `候选重复被拒绝`() {
        val alternative = TimeExpr.vague("下周三", base, zone)

        assertThrows(IllegalArgumentException::class.java) {
            TimeParseResult(
                expr = resolved(),
                needsConfirmation = false,
                confidence = 0.9f,
                reason = null,
                alternatives = listOf(alternative, alternative),
            )
        }
    }

    @Test
    fun `合法候选被接受`() {
        val first = TimeExpr.deadlineAt("周五前", base, base + CommitmentFixtures.DAY, zone)
        val second = TimeExpr.deadlineAt("下周一前", base, base + 4 * CommitmentFixtures.DAY, zone)

        val result = TimeParseResult(
            expr = first,
            needsConfirmation = false,
            confidence = 0.9f,
            reason = null,
            alternatives = listOf(first, second),
        )

        assertTrue(result.hasAlternatives)
        assertEquals(2, result.alternatives.size)
    }
}
