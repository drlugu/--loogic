package cn.edu.csu.loogic.core.commitment.extract

import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.Owner
import cn.edu.csu.loogic.core.commitment.TimePrecision
import cn.edu.csu.loogic.core.commitment.assembly.AssemblyPipeline
import cn.edu.csu.loogic.core.commitment.assembly.AssemblyRunResult
import cn.edu.csu.loogic.core.commitment.assembly.CommitmentAssembler
import cn.edu.csu.loogic.core.commitment.assembly.MessageForAssembly
import cn.edu.csu.loogic.core.commitment.assembly.ZoneResolver
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** M2 规则抽取器 + 端到端装配（消息 → 事项 + 时间 → 待确认承诺）。 */
class RuleBasedExtractorTest {

    private val zoneId = "Asia/Shanghai"
    private val baseMillis: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()
    private val nowMillis = baseMillis + 1_000

    private fun millis(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()

    private fun message(text: String, sender: String? = "张三") = MessageForAssembly(
        messageId = "m-${text.hashCode()}",
        text = text,
        receivedAtMillis = baseMillis,
        sender = sender,
        conversationKey = "conv-1",
        sourcePackage = "com.tencent.mm",
    )

    private fun pipeline() = AssemblyPipeline(
        zoneResolver = ZoneResolver { zoneId },
        extractor = RuleBasedExtractor(),
        assembler = CommitmentAssembler(),
    )

    private fun AssemblyRunResult.completed(): cn.edu.csu.loogic.core.commitment.assembly.AssemblyResult {
        assertTrue("期望装配成功：$this", this is AssemblyRunResult.Completed)
        return (this as AssemblyRunResult.Completed).result
    }

    private fun extract(text: String): cn.edu.csu.loogic.core.commitment.assembly.ExtractionOutput {
        val input = cn.edu.csu.loogic.core.commitment.assembly.ExtractionInput(
            messageId = "m",
            text = text,
            receivedAtMillis = baseMillis,
            sender = "张三",
            conversationKey = "conv-1",
            sourcePackage = "com.tencent.mm",
            zoneId = zoneId,
        )
        return RuleBasedExtractor().extract(input)
    }

    @Test
    fun `单事项单时间 抽取并绑定`() {
        val text = "明天9点开会"

        val result = pipeline().process(message(text), nowMillis).completed()

        assertEquals(1, result.commitments.size)
        assertEquals("开会", result.commitments.single().what)
        assertEquals(millis(2026, 11, 21, 9), result.commitments.single().time?.startMillis)
    }

    @Test
    fun `两个事项两个时间 分别绑定`() {
        val text = "明天9点开会，后天交报告"

        val result = pipeline().process(message(text), nowMillis).completed()

        assertEquals(2, result.commitments.size)
        assertEquals("开会", result.commitments[0].what)
        assertEquals(millis(2026, 11, 21, 9), result.commitments[0].time?.startMillis)
        assertEquals("交报告", result.commitments[1].what)
        assertEquals(millis(2026, 11, 22, 0), result.commitments[1].time?.startMillis)
    }

    @Test
    fun `没有承诺线索的消息不产事项`() {
        assertEquals(0, extract("在吗").items.size)
        assertEquals(0, extract("哈哈哈").items.size)
    }

    @Test
    fun `问句不产事项`() {
        assertEquals(0, extract("明天开会吗？").items.size)
    }

    @Test
    fun `无时间但有动作 产出待确认事项`() {
        val text = "记得带伞"

        val output = extract(text)
        assertEquals(1, output.items.size)
        assertEquals("带伞", output.items.single().what)
        assertTrue(output.timeSpans.isEmpty())

        val result = pipeline().process(message(text), nowMillis).completed()
        assertNull(result.commitments.single().time)
        assertTrue(result.commitments.single().needsConfirm)
    }

    @Test
    fun `截止表达被识别为时间片段`() {
        val text = "周五前交报告"

        val output = extract(text)
        assertEquals(1, output.timeSpans.size)
        assertEquals("周五前", output.timeSpans.single().timeText)

        val result = pipeline().process(message(text), nowMillis).completed()
        assertTrue(result.commitments.single().time?.isDeadline == true)
    }

    @Test
    fun `你字句判为对方承诺`() {
        val text = "你明天把报告发我"

        val output = extract(text)
        assertEquals(1, output.items.size)
        assertEquals(CommitmentDirection.OTHER, output.items.single().direction)
        assertEquals(Owner.Person("张三"), output.items.single().owner)
    }

    @Test
    fun `尽快类表达交给解析器判为模糊`() {
        val text = "尽快完成报告"

        val result = pipeline().process(message(text), nowMillis).completed()

        assertEquals(TimePrecision.VAGUE, result.commitments.single().time?.precision)
        assertTrue(result.commitments.single().needsConfirm)
    }

    @Test
    fun `全角数字也能抽取且证据保持原文`() {
        val text = "２０２６年１１月２３日 ０９：３０ 开会"

        val output = extract(text)
        assertEquals(1, output.timeSpans.size)
        assertEquals("２０２６年１１月２３日 ０９：３０", output.timeSpans.single().timeText)
        assertEquals(1, output.items.size)
        assertTrue(output.items.single().quote.contains("开会"))
    }

    @Test
    fun `时刻与时段组合成一个时间片段`() {
        val output = extract("明天下午三点见")

        assertEquals(1, output.timeSpans.size)
        assertEquals("明天下午三点", output.timeSpans.single().timeText)
    }
}
