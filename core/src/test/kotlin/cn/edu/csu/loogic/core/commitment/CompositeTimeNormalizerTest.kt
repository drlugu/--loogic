package cn.edu.csu.loogic.core.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 组合器：只有"不认识"才回退；明确结论与程序错误都必须原样传出去。 */
class CompositeTimeNormalizerTest {

    private val base = CommitmentFixtures.MESSAGE_AT
    private val zone = "Asia/Shanghai"

    /** 固定返回一个结果的桩解析器。 */
    private class StubNormalizer(
        private val result: TimeParseResult? = null,
        private val error: RuntimeException? = null,
    ) : TimeNormalizer {
        override fun parse(text: String, receivedAtMillis: Long, zoneId: String): TimeParseResult {
            error?.let { throw it }
            return result!!
        }
    }

    private fun unresolved(): TimeParseResult = TimeParseResult(
        expr = TimeExpr.vague("文本", base, zone),
        needsConfirmation = true,
        confidence = 0f,
        reason = ParseReason.UNSUPPORTED_FORMAT,
    )

    private fun resolvedDate(): TimeParseResult = DateRuleNormalizer().parse("明天", base, zone)

    @Test
    fun `至少需要一个委托`() {
        assertThrows(IllegalArgumentException::class.java) {
            CompositeTimeNormalizer(delegates = emptyList())
        }
    }

    @Test
    fun `日期规则命中时直接返回`() {
        val composite = CompositeTimeNormalizer(listOf(DateRuleNormalizer()))

        val result = composite.parse("明天开会", base, zone)

        assertEquals(TimePrecision.DAY, result.expr.precision)
        assertEquals(null, result.reason)
    }

    @Test
    fun `全部不认识时回退为模糊且需确认`() {
        val composite = CompositeTimeNormalizer(listOf(DateRuleNormalizer()))

        val result = composite.parse("在吗", base, zone)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertEquals(ParseReason.UNSUPPORTED_FORMAT, result.reason)
        assertTrue(result.needsConfirmation)
    }

    @Test
    fun `明确结论不会被回退吞掉`() {
        val missingYear = TimeParseResult(
            expr = TimeExpr.vague("11月23日", base, zone),
            needsConfirmation = true,
            confidence = 0f,
            reason = ParseReason.MISSING_YEAR,
        )
        val composite = CompositeTimeNormalizer(
            delegates = listOf(StubNormalizer(missingYear), DateRuleNormalizer()),
        )

        val result = composite.parse("11月23日", base, zone)

        assertEquals(ParseReason.MISSING_YEAR, result.reason)
    }

    @Test
    fun `按顺序尝试多个委托`() {
        val composite = CompositeTimeNormalizer(
            delegates = listOf(StubNormalizer(unresolved()), DateRuleNormalizer()),
        )

        val result = composite.parse("明天", base, zone)

        assertEquals(TimePrecision.DAY, result.expr.precision)
    }

    @Test
    fun `规则解析器的程序错误必须抛出 不被回退掩盖`() {
        val composite = CompositeTimeNormalizer(
            delegates = listOf(StubNormalizer(error = IllegalStateException("内部错误"))),
        )

        assertThrows(IllegalStateException::class.java) {
            composite.parse("明天", base, zone)
        }
    }

    @Test
    fun `回退实现也会做输入校验`() {
        val composite = CompositeTimeNormalizer(listOf(DateRuleNormalizer()))

        assertThrows(IllegalArgumentException::class.java) {
            composite.parse("明天", base, "Mars/Olympus")
        }
    }

    @Test
    fun `截止解析器优先 且不干扰普通日程`() {
        val composite = CompositeTimeNormalizer(
            listOf(DeadlineRuleNormalizer(), DateTimeRuleNormalizer()),
        )

        val deadline = composite.parse("周五前完成", base, zone)
        assertTrue("周五前应走截止", deadline.expr.isDeadline)
        assertFalse("截止不占用时间", deadline.expr.occupiesTime)

        val meeting = composite.parse("明天9点开会", base, zone)
        assertFalse("普通日程不是截止", meeting.expr.isDeadline)
        assertEquals(TimePrecision.HOUR, meeting.expr.precision)
        assertTrue(meeting.expr.occupiesTime)
    }
}
