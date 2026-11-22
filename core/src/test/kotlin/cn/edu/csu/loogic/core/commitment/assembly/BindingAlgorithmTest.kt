package cn.edu.csu.loogic.core.commitment.assembly

import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.TimePrecision
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T3-P2：独立事项 × 独立时间片段的绑定算法。
 *
 * 重点不是"能绑上"，而是**知道什么时候不该绑**：
 * 数量不等、交替被打断、跨分句、同一事项多时间……都必须落到歧义或空时间。
 */
class BindingAlgorithmTest {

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

    private fun item(what: String, text: String, itemSpan: TextSpan? = null, confidence: Float = 0.9f) =
        ItemDraft(what = what, quote = text, itemSpan = itemSpan, confidence = confidence)

    private fun time(text: String, sub: String) =
        TimeSpanDraft(timeText = sub, quote = text, timeSpan = span(text, sub))

    private fun pipelineOf(
        items: List<ItemDraft>,
        spans: List<TimeSpanDraft>,
        assembler: CommitmentAssembler = CommitmentAssembler(),
    ) = AssemblyPipeline(ZoneResolver { zoneId }, BindingExtractor { ExtractionOutput(items, spans) }, assembler)

    private fun AssemblyRunResult.completed(): AssemblyResult {
        assertTrue("期望装配成功：$this", this is AssemblyRunResult.Completed)
        return (this as AssemblyRunResult.Completed).result
    }

    // ---- 1. 唯一绑定 ----

    @Test
    fun `一事项一时间 唯一绑定`() {
        val text = "明天9点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        val c = result.commitments.single()
        assertEquals(millis(2026, 11, 21, 9), c.time?.startMillis)
        assertFalse(c.needsConfirm)
        assertTrue(result.issues.isEmpty())
    }

    // ---- 2. 两事项两时间，关系明确（严格交替） ----

    @Test
    fun `两事项两时间 严格交替时分别绑定`() {
        val text = "明天9点开会，后天15点交报告"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("交报告", text, span(text, "交报告")),
            ),
            spans = listOf(time(text, "明天9点"), time(text, "后天15点")),
        ).process(message(text), nowMillis).completed()

        assertEquals(2, result.commitments.size)
        assertEquals(millis(2026, 11, 21, 9), result.commitments[0].time?.startMillis)
        assertEquals(millis(2026, 11, 22, 15), result.commitments[1].time?.startMillis)
        assertTrue(result.issues.isEmpty())
    }

    // ---- 3. 两事项两时间，关系不明确 ----

    @Test
    fun `两事项两时间 交替被打断时不猜`() {
        val text = "开会交报告明天9点后天15点"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("交报告", text, span(text, "交报告")),
            ),
            spans = listOf(time(text, "明天9点"), time(text, "后天15点")),
        ).process(message(text), nowMillis).completed()

        assertEquals(2, result.commitments.size)
        result.commitments.forEach {
            assertNull("关系不明确时不得给出确定时间", it.time)
            assertTrue(it.needsConfirm)
        }
        assertEquals(2, result.issues.count { it.code == AssemblyIssueCode.AMBIGUOUS_BINDING })
    }

    // ---- 4. 一个时间被多个事项争用 ----

    @Test
    fun `一时间内多事项 判为歧义`() {
        val text = "明天9点开会交报告"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("交报告", text, span(text, "交报告")),
            ),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        result.commitments.forEach { assertNull(it.time) }
        assertTrue(result.issues.count { it.code == AssemblyIssueCode.AMBIGUOUS_BINDING } >= 2)
    }

    // ---- 5. 一事项无时间 ----

    @Test
    fun `事项没有时间 保持 null`() {
        val text = "记得带伞"
        val result = pipelineOf(
            items = listOf(item("带伞", text, span(text, "带伞"))),
            spans = emptyList(),
        ).process(message(text), nowMillis).completed()

        assertNull(result.commitments.single().time)
        assertTrue(result.issues.isEmpty())
    }

    // ---- 6. 一时间无事项 ----

    @Test
    fun `时间没有事项 记为 UNBOUND_TIME_SPAN`() {
        val text = "明天9点。记得带伞。"
        val result = pipelineOf(
            items = listOf(item("带伞", text, span(text, "带伞"))),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        assertTrue(result.issues.any { it.code == AssemblyIssueCode.UNBOUND_TIME_SPAN })
        assertTrue(result.unboundSpans.contains(span(text, "明天9点")))
        assertNull(result.commitments.single().time)
    }

    // ---- 7 / 8. 时间在前 / 在后 ----

    @Test
    fun `时间在事项之前 正确绑定`() {
        val text = "明天9点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        assertEquals(millis(2026, 11, 21, 9), result.commitments.single().time?.startMillis)
    }

    @Test
    fun `时间在事项之后 正确绑定`() {
        val text = "开会定在明天9点"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        assertEquals(millis(2026, 11, 21, 9), result.commitments.single().time?.startMillis)
    }

    // ---- 9. 跨分句不继承 ----

    @Test
    fun `跨分句不自动继承`() {
        val text = "明天9点开会。带材料。"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("带材料", text, span(text, "带材料")),
            ),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        assertEquals(2, result.commitments.size)
        assertEquals(millis(2026, 11, 21, 9), result.commitments[0].time?.startMillis)
        assertNull("第二句不得继承", result.commitments[1].time)
    }

    // ---- 10. 同一事项多个时间 ----

    @Test
    fun `同一事项连接符相连的两个时间 合并为一个区间`() {
        val text = "明天9点到11点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(time(text, "明天9点"), time(text, "11点")),
        ).process(message(text), nowMillis).completed()

        val c = result.commitments.single()
        assertEquals(TimePrecision.HOUR, c.time?.precision)
        assertEquals(millis(2026, 11, 21, 9), c.time?.startMillis)
        assertEquals(millis(2026, 11, 21, 11), c.time?.endMillis)
    }

    @Test
    fun `同一事项两个不相关时间 判为歧义`() {
        val text = "明天9点或后天15点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(time(text, "明天9点"), time(text, "后天15点")),
        ).process(message(text), nowMillis).completed()

        assertNull(result.commitments.single().time)
        assertTrue(result.issues.any { it.code == AssemblyIssueCode.AMBIGUOUS_BINDING })
    }

    // ---- 11. 位置相近的两个事项不得合并 ----

    @Test
    fun `位置相近的两个不同事项 各自成条`() {
        val text = "开会准备报告"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, TextSpan(0, 2)),
                item("准备报告", text, TextSpan(2, 6)),
            ),
            spans = emptyList(),
        ).process(message(text), nowMillis).completed()

        assertEquals("不得因位置相近合并", 2, result.commitments.size)
        assertEquals(setOf("开会", "准备报告"), result.commitments.map { it.what }.toSet())
    }

    // ---- 12. 高置信度不能替代明确归属 ----

    @Test
    fun `置信度很高但归属不明确 仍然歧义`() {
        val text = "开会交报告明天9点"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会"), confidence = 0.99f),
                item("交报告", text, span(text, "交报告"), confidence = 0.99f),
            ),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        result.commitments.forEach {
            assertNull("置信度高不等于归属明确", it.time)
            assertTrue(it.needsConfirm)
        }
    }

    // ---- 13. Emoji / 中英混合的 UTF-16 偏移 ----

    @Test
    fun `Emoji 与中英混合文本的偏移正确`() {
        val text = "明天9点😀report 开会"
        val result = pipelineOf(
            items = listOf(item("report", text, span(text, "report"))),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        val c = result.commitments.single()
        assertEquals("report", c.what)
        assertEquals(millis(2026, 11, 21, 9), c.time?.startMillis)
    }

    // ---- 14. timeDetails 关联完整性 ----

    @Test
    fun `timeDetails 只关联真实存在的承诺 且无孤立记录`() {
        val text = "明天9点开会。带材料。"
        val result = pipelineOf(
            items = listOf(
                item("开会", text, span(text, "开会")),
                item("带材料", text, span(text, "带材料")),
            ),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        val ids = result.commitments.map { it.id }.toSet()
        assertTrue(result.timeDetails.keys.all { it in ids })
        val withTime = result.commitments.single { it.time != null }
        val withoutTime = result.commitments.single { it.time == null }
        assertTrue(result.timeDetails.containsKey(withTime.id))
        assertFalse("没有时间表达的事项不应有 timeDetails", result.timeDetails.containsKey(withoutTime.id))
    }

    // ---- 状态边界 ----

    @Test
    fun `装配只产生 CANDIDATE`() {
        val text = "明天9点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(time(text, "明天9点")),
        ).process(message(text), nowMillis).completed()

        assertEquals(CommitmentStatus.CANDIDATE, result.commitments.single().status)
    }

    // ---- 区间边界：重叠 / 空 / 越界 / 相邻 ----

    @Test
    fun `重叠的时间片段 显式判为无效且不参与绑定`() {
        val text = "明天9点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(
                TimeSpanDraft("明天9点", text, TextSpan(0, 4)),
                TimeSpanDraft("天9点", text, TextSpan(1, 4)),
            ),
        ).process(message(text), nowMillis).completed()

        assertTrue(
            "重叠必须产生可诊断的失败结果",
            result.issues.any { it.code == AssemblyIssueCode.INVALID_EXTRACTION && it.detail?.contains("重叠") == true },
        )
        assertNull("重叠片段不得参与绑定", result.commitments.single().time)
        assertTrue(result.unboundSpans.any { it.overlaps(TextSpan(1, 4)) })
    }

    @Test
    fun `空的时间片段 判为无效`() {
        val text = "明天9点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(TimeSpanDraft("", text, TextSpan(0, 0))),
        ).process(message(text), nowMillis).completed()

        assertTrue(result.issues.any { it.code == AssemblyIssueCode.INVALID_EXTRACTION })
        assertNull(result.commitments.single().time)
    }

    @Test
    fun `越界的时间片段 判为无效`() {
        val text = "明天9点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(TimeSpanDraft("明天9点", text, TextSpan(0, text.length + 3))),
        ).process(message(text), nowMillis).completed()

        assertTrue(result.issues.any { it.code == AssemblyIssueCode.INVALID_EXTRACTION })
        assertNull(result.commitments.single().time)
    }

    @Test
    fun `相邻但不被连接符分隔的两个片段 不合并`() {
        val text = "明天9点后天15点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text, span(text, "开会"))),
            spans = listOf(
                TimeSpanDraft("明天9点", text, TextSpan(0, 4)),
                TimeSpanDraft("后天15点", text, TextSpan(4, 9)),
            ),
        ).process(message(text), nowMillis).completed()

        assertNull("相邻但无语义连接，不得合并成一个区间", result.commitments.single().time)
        assertTrue(result.issues.any { it.code == AssemblyIssueCode.AMBIGUOUS_BINDING })
    }
}
