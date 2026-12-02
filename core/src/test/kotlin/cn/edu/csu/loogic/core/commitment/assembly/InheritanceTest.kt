package cn.edu.csu.loogic.core.commitment.assembly

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T3-P4：跨句继承（同上/也是/同样）与复杂多时间场景。
 *
 * 继承只在**显式指代 + 紧邻上一分句恰好一个直接绑定的时间**时发生；
 * 不链式继承、不因"看起来相关"而继承。
 */
class InheritanceTest {

    private val zoneId = "Asia/Shanghai"
    private val baseMillis: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()
    private val nowMillis = baseMillis + 1_000

    private fun millis(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun message(text: String, id: String = "m-1") = MessageForAssembly(
        messageId = id,
        text = text,
        receivedAtMillis = baseMillis,
        sender = "张三",
        conversationKey = "conv-1",
        sourcePackage = "com.tencent.mm",
    )

    private fun span(text: String, sub: String): TextSpan {
        val start = text.indexOf(sub)
        require(start >= 0) { "测试文本里没有『$sub』：$text" }
        return TextSpan(start, start + sub.length)
    }

    private fun item(what: String, quote: String, itemSpan: TextSpan? = null) =
        ItemDraft(what = what, quote = quote, itemSpan = itemSpan, confidence = 0.9f)

    private fun time(text: String, sub: String) =
        TimeSpanDraft(timeText = sub, quote = text, timeSpan = span(text, sub))

    private fun pipelineOf(items: List<ItemDraft>, spans: List<TimeSpanDraft>) =
        AssemblyPipeline(ZoneResolver { zoneId }, BindingExtractor { ExtractionOutput(items, spans) })

    private fun AssemblyRunResult.completed(): AssemblyResult {
        assertTrue("期望装配成功：$this", this is AssemblyRunResult.Completed)
        return (this as AssemblyRunResult.Completed).result
    }

    @Test
    fun `同上 继承紧邻上一分句的唯一时间`() {
        val text = "明天9点开会。同样安排评审。"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("安排评审", text, span(text, "安排评审")),
            ),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        assertEquals(2, result.commitments.size)
        assertEquals(millis(2026, 11, 21, 9), result.commitments[0].time?.startMillis)
        assertEquals("继承同一时间", millis(2026, 11, 21, 9), result.commitments[1].time?.startMillis)
        assertTrue("继承必须要求确认", result.commitments[1].needsConfirm)
        assertTrue(result.notices.any { it.code == AssemblyNoticeCode.INHERITED_TIME })
    }

    @Test
    fun `指代词但上一分句无时间 判为指代不明`() {
        val text = "开会。同样安排评审。"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("安排评审", text, span(text, "安排评审")),
            ),
            spans = emptyList(),
        ).process(message(text), nowMillis).completed()

        assertNull(result.commitments[1].time)
        assertTrue(result.issues.any { it.code == AssemblyIssueCode.AMBIGUOUS_BINDING && it.detail?.contains("指代词") == true })
    }

    @Test
    fun `指代词但上一分句有两个时间 判为指代不明`() {
        val text = "明天9点开会，后天3点评审。同样提交报告。"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("评审", text, span(text, "评审")),
                item("提交报告", text, span(text, "提交报告")),
            ),
            spans = listOf(time(text, "明天9点"), time(text, "后天3点")),
        ).process(message(text), nowMillis).completed()

        assertNull("上一分句有两个时间时不得继承", result.commitments[2].time)
        assertTrue(result.issues.any { it.code == AssemblyIssueCode.AMBIGUOUS_BINDING })
    }

    @Test
    fun `没有指代词就不继承`() {
        val text = "明天9点开会。带材料。"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("带材料", text, span(text, "带材料")),
            ),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        assertNull(result.commitments[1].time)
        assertTrue(result.notices.none { it.code == AssemblyNoticeCode.INHERITED_TIME })
    }

    @Test
    fun `不允许链式继承`() {
        val text = "明天9点开会。同样评审。同样提交报告。"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("评审", text, span(text, "评审")),
                item("提交报告", text, span(text, "提交报告")),
            ),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        assertEquals(millis(2026, 11, 21, 9), result.commitments[1].time?.startMillis)
        assertNull("第二跳不得继承（源分句只有继承而来的时间）", result.commitments[2].time)
    }

    @Test
    fun `三个分句各自绑定 互不影响`() {
        val text = "明天9点开会。后天15点评审。2026年11月25日10点提交。"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("评审", text, span(text, "评审")),
                item("提交", text, span(text, "提交")),
            ),
            spans = listOf(
                time(text, "明天9点"),
                time(text, "后天15点"),
                time(text, "2026年11月25日10点"),
            ),
        ).process(message(text), nowMillis).completed()

        assertEquals(3, result.commitments.size)
        assertEquals(millis(2026, 11, 21, 9), result.commitments[0].time?.startMillis)
        assertEquals(millis(2026, 11, 22, 15), result.commitments[1].time?.startMillis)
        assertEquals(millis(2026, 11, 25, 10), result.commitments[2].time?.startMillis)
        assertTrue(result.issues.isEmpty())
    }

    @Test
    fun `三事项两时间 判为歧义`() {
        val text = "开会评审提交报告明天9点后天15点"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("评审", text, span(text, "评审")),
                item("提交报告", text, span(text, "提交报告")),
            ),
            spans = listOf(time(text, "明天9点"), time(text, "后天15点")),
        ).process(message(text), nowMillis).completed()

        result.commitments.forEach { assertNull(it.time) }
        assertTrue(result.issues.count { it.code == AssemblyIssueCode.AMBIGUOUS_BINDING } >= 3)
    }
}
