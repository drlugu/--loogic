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
    fun `答复也是动作线索`() {
        // T-24 评测暴露：「答复」不在线索词表里导致「我三天内给你答复」漏抽
        val output = extract("我三天内给你答复")

        assertEquals(1, output.items.size)
        assertTrue(output.items.single().what.contains("答复"))
    }

    @Test
    fun `问号作为分句符时整句仍是问句`() {
        // 分句会把问号切掉，段尾文本看起来像陈述句；T-24 修复后必须按段尾问号判问句
        assertEquals(0, extract("这周日一起吃个饭？").items.size)
        assertEquals(0, extract("明天能交？").items.size)
        assertEquals(0, extract("明天能交?").items.size)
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
    fun `句首第一人称即使出现你也是我方承诺`() {
        // 「我给你答复」是我答应你：方向 ME、责任人是我（旧实现见"你"就判 OTHER）
        val output = extract("我三天内给你答复")

        assertEquals(1, output.items.size)
        assertEquals(CommitmentDirection.ME, output.items.single().direction)
        assertEquals(Owner.Self, output.items.single().owner)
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

    @Test
    fun `周几加时刻能端到端解析`() {
        // base = 2026-11-20（周五）10:00；下周三 = 2026-11-25
        val result = pipeline().process(message("下周三下午三点开会"), nowMillis).completed()

        assertEquals(1, result.commitments.size)
        assertEquals("开会", result.commitments.single().what)
        assertEquals(TimePrecision.HOUR, result.commitments.single().time?.precision)
        assertEquals(millis(2026, 11, 25, 15), result.commitments.single().time?.startMillis)
        assertEquals(millis(2026, 11, 25, 16), result.commitments.single().time?.endMillis)
    }

    @Test
    fun `请求类句子当前仍作为候选产出（评测口径差异 待决）`() {
        // 标注口径（docs/标注与评测.md）判「请求」不算承诺，但抽取器当前是候选生成器，会产出候选；
        // 因此合成评测里这类样本记为 FP。若后续加保守过滤，本测试与文档 6.4 需同步修改。
        val output = extract("你上次说的那个链接发我一下")

        assertEquals(1, output.items.size)
    }

    @Test
    fun `提醒类句子当前仍作为候选产出（评测口径差异 待决）`() {
        // 同 6.4：「记得带电脑」是提醒，严格标注不算承诺；当前候选择策略仍会产出。
        val output = extract("明天9点开会记得带电脑")

        assertEquals(1, output.items.size)
    }
}
