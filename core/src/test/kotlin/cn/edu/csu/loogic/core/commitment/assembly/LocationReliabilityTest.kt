package cn.edu.csu.loogic.core.commitment.assembly

import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T3-P3：定位不可靠时的降级。
 *
 * 核心不是"能否找到位置"，而是**找不到可靠位置时绝不假装找到**：
 * 不绑时间、要求确认、身份降级且不得碰撞。
 */
class LocationReliabilityTest {

    private val zoneId = "Asia/Shanghai"
    private val baseMillis: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli()
    private val nowMillis = baseMillis + 1_000

    private fun message(text: String, id: String = "m-1") = MessageForAssembly(
        messageId = id,
        text = text,
        receivedAtMillis = baseMillis,
        sender = "张三",
        conversationKey = "conv-1",
        sourcePackage = "com.tencent.mm",
    )

    private fun item(what: String, quote: String, itemSpan: TextSpan? = null, confidence: Float = 0.9f) =
        ItemDraft(what = what, quote = quote, itemSpan = itemSpan, confidence = confidence)

    private fun span(text: String, sub: String): TextSpan {
        val start = text.indexOf(sub)
        require(start >= 0) { "测试文本里没有『$sub』：$text" }
        return TextSpan(start, start + sub.length)
    }

    private fun pipelineOf(
        items: List<ItemDraft>,
        spans: List<TimeSpanDraft> = emptyList(),
        assembler: CommitmentAssembler = CommitmentAssembler(),
    ) = AssemblyPipeline(ZoneResolver { zoneId }, BindingExtractor { ExtractionOutput(items, spans) }, assembler)

    private fun AssemblyRunResult.completed(): AssemblyResult {
        assertTrue("期望装配成功：$this", this is AssemblyRunResult.Completed)
        return (this as AssemblyRunResult.Completed).result
    }

    private fun duplicatedText() = "明天9点开会。明天9点开会。"

    // ---- 1 / 3. 相同引文出现两次：不合并、弱身份不同 ----

    @Test
    fun `相同引文出现两次 两个事项不合并且身份不同`() {
        val text = duplicatedText()
        val quote = "明天9点开会"

        val result = pipelineOf(
            items = listOf(
                item("开会", quote),
                item("开会", quote),
            ),
        ).process(message(text), nowMillis).completed()

        assertEquals("不得因相同引文合并", 2, result.commitments.size)
        assertEquals("弱身份必须能区分", 2, result.commitments.map { it.id }.toSet().size)
        result.commitments.forEach {
            assertNull("定位不可靠时不得绑定时间", it.time)
            assertTrue("定位不可靠必须要求确认", it.needsConfirm)
            assertEquals(CommitmentStatus.CANDIDATE, it.status)
        }
        assertEquals(2, result.issues.count { it.code == AssemblyIssueCode.UNRELIABLE_LOCATION })
    }

    // ---- 2. 相同引文 + 时间片段：不得错误继承 ----

    @Test
    fun `定位不可靠时不把时间片段强行绑给任一事项`() {
        val text = duplicatedText()
        val quote = "明天9点开会"

        val result = pipelineOf(
            items = listOf(item("开会", quote), item("开会", quote)),
            spans = listOf(TimeSpanDraft("明天9点", text, TextSpan(0, 4))),
        ).process(message(text), nowMillis).completed()

        result.commitments.forEach { assertNull("不得把同一时间分配给多个事项", it.time) }
        assertTrue(result.issues.any { it.code == AssemblyIssueCode.UNBOUND_TIME_SPAN })
    }

    // ---- 4. 相同输入重放：弱身份稳定 ----

    @Test
    fun `相同输入重放 弱身份保持稳定`() {
        val text = duplicatedText()
        val quote = "明天9点开会"
        val assembler = CommitmentAssembler()
        val pipeline = pipelineOf(listOf(item("开会", quote), item("开会", quote)), assembler = assembler)

        val first = pipeline.process(message(text), nowMillis).completed()
        val second = pipeline.process(message(text), nowMillis).completed()

        assertEquals(2, first.commitments.size)
        assertTrue("重放必须被去重，而不是生成新身份", second.commitments.isEmpty())
        assertTrue(second.notices.any { it.code == AssemblyNoticeCode.DUPLICATE_IGNORED })
    }

    // ---- 5. 不同消息的弱身份不参与跨消息去重 ----

    @Test
    fun `不同消息的弱身份不互相去重`() {
        val text = duplicatedText()
        val quote = "明天9点开会"
        val assembler = CommitmentAssembler()
        val pipeline = pipelineOf(listOf(item("开会", quote), item("开会", quote)), assembler = assembler)

        val first = pipeline.process(message(text, id = "m-1"), nowMillis).completed()
        val second = pipeline.process(message(text, id = "m-2"), nowMillis).completed()

        assertEquals(2, first.commitments.size)
        assertEquals("不同消息不得被当成重复", 2, second.commitments.size)
        assertTrue(first.commitments.map { it.id }.toSet().intersect(second.commitments.map { it.id }.toSet()).isEmpty())
    }

    // ---- 6. NFC / NFD 不能错误匹配 ----

    @Test
    fun `组合字符形式不同的引文 不能匹配`() {
        val text = "caf\u00E9 明天9点开会"          // 原文是 NFC
        val decomposed = "cafe\u0301 明天9点开会"   // 引文是 NFD

        val result = pipelineOf(items = listOf(item("开会", decomposed)))
            .process(message(text), nowMillis).completed()

        assertTrue(result.commitments.isEmpty())
        assertTrue("引文必须取自原文", result.issues.any { it.code == AssemblyIssueCode.INVALID_EXTRACTION })
    }

    // ---- 7. itemSpan 与 quote 不一致必须拒绝 ----

    @Test
    fun `itemSpan 超出引文范围 必须拒绝`() {
        val text = "明天9点开会"
        val bad = ItemDraft(
            what = "开会",
            quote = "明天9点",
            itemSpan = span(text, "开会"),   // 位置不在引文"明天9点"内
            confidence = 0.9f,
        )

        val result = pipelineOf(items = listOf(bad))
            .process(message(text), nowMillis).completed()

        assertTrue(result.commitments.isEmpty())
        assertTrue(result.issues.any { it.code == AssemblyIssueCode.INVALID_EXTRACTION })
    }

    // ---- 8. 多次匹配不得默认用第一次出现的位置 ----

    @Test
    fun `多次匹配不取第一次出现位置`() {
        val text = duplicatedText()
        val quote = "明天9点开会"

        // 若按首次出现定位，事项会落在 [0,6) 并与第一个时间片段绑定；这里必须完全不可定位
        val result = pipelineOf(
            items = listOf(item("开会", quote)),
            spans = listOf(TimeSpanDraft("明天9点", text, TextSpan(0, 4))),
        ).process(message(text), nowMillis).completed()

        assertTrue(result.issues.any { it.code == AssemblyIssueCode.UNRELIABLE_LOCATION })
        assertNull(result.commitments.single().time)
    }

    // ---- 唯一匹配仍是可信定位 ----

    @Test
    fun `唯一匹配的引文可以正常绑定`() {
        val text = "明天9点开会"
        val result = pipelineOf(
            items = listOf(item("开会", text)),
            spans = listOf(TimeSpanDraft("明天9点", text, TextSpan(0, 4))),
        ).process(message(text), nowMillis).completed()

        val c = result.commitments.single()
        assertEquals(LocalDateTime.of(2026, 11, 21, 9, 0).atZone(ZoneId.of(zoneId)).toInstant().toEpochMilli(), c.time?.startMillis)
        assertFalse(c.needsConfirm)
        assertTrue(result.issues.isEmpty())
    }
}
