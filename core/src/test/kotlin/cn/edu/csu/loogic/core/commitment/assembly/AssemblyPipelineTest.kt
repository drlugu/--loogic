package cn.edu.csu.loogic.core.commitment.assembly

import cn.edu.csu.loogic.core.commitment.CommitmentDirection
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.Owner
import cn.edu.csu.loogic.core.commitment.ParseReason
import cn.edu.csu.loogic.core.commitment.TimeBaseSource
import cn.edu.csu.loogic.core.commitment.TimePrecision
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T3-P1 端到端：MessageForAssembly → 时区准备 → FakeExtractor → CommitmentAssembler。
 *
 * 全部使用固定时间与显式时区，不依赖机器当前时间；不触碰日历与 UI。
 */
class AssemblyPipelineTest {

    private val shanghai = "Asia/Shanghai"
    private val baseMillis: Long = LocalDateTime.of(2026, 11, 20, 10, 0)
        .atZone(ZoneId.of(shanghai)).toInstant().toEpochMilli()
    private val nowMillis = baseMillis + 1_000

    private fun millis(y: Int, m: Int, d: Int, h: Int, min: Int = 0, zone: String = shanghai): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()

    private fun message(
        text: String,
        id: String = "m-1",
        conversation: String? = "conv-1",
        at: Long = baseMillis,
        source: String? = "com.tencent.mm",
    ) = MessageForAssembly(
        messageId = id,
        text = text,
        receivedAtMillis = at,
        sender = "张三",
        conversationKey = conversation,
        sourcePackage = source,
    )

    private fun span(text: String, sub: String): TextSpan {
        val start = text.indexOf(sub)
        require(start >= 0) { "测试文本里没有『$sub』：$text" }
        return TextSpan(start, start + sub.length)
    }

    private fun draft(
        what: String,
        quote: String,
        itemSpan: TextSpan?,
        timeText: String? = null,
        timeSpan: TextSpan? = null,
        direction: CommitmentDirection = CommitmentDirection.ME,
        owner: Owner = Owner.Self,
        confidence: Float = 0.9f,
    ) = ExtractionDraft(
        direction = direction,
        owner = owner,
        what = what,
        quote = quote,
        confidence = confidence,
        timeText = timeText,
        timeSpan = timeSpan,
        itemSpan = itemSpan,
    )

    private fun pipeline(
        drafts: List<ExtractionDraft>,
        deviceZone: String? = shanghai,
        assembler: CommitmentAssembler = CommitmentAssembler(),
    ) = AssemblyPipeline(ZoneResolver { deviceZone }, DraftExtractor { drafts }, assembler)

    private fun pipelineOf(
        items: List<ItemDraft>,
        spans: List<TimeSpanDraft>,
        deviceZone: String? = shanghai,
        assembler: CommitmentAssembler = CommitmentAssembler(),
    ) = AssemblyPipeline(
        ZoneResolver { deviceZone },
        BindingExtractor { ExtractionOutput(items, spans) },
        assembler,
    )

    private fun AssemblyRunResult.completed(): AssemblyResult {
        assertTrue("期望装配成功，实际时区失败：$this", this is AssemblyRunResult.Completed)
        return (this as AssemblyRunResult.Completed).result
    }

    // ---- T1 单事项单时间 ----

    @Test
    fun `T1 明天9点开会 产出整点候选`() {
        val text = "明天9点开会"
        val drafts = listOf(draft("开会", text, span(text, "开会"), "明天9点", span(text, "明天9点")))

        val result = pipeline(drafts).process(message(text), nowMillis).completed()

        assertEquals(1, result.commitments.size)
        val c = result.commitments.single()
        assertEquals(CommitmentStatus.CANDIDATE, c.status)
        assertEquals(TimePrecision.HOUR, c.time?.precision)
        assertEquals(millis(2026, 11, 21, 9), c.time?.startMillis)
        assertEquals(millis(2026, 11, 21, 10), c.time?.endMillis)
        assertFalse("无歧义时不需要确认", c.needsConfirm)
        assertEquals("时间基准必须是消息接收时间", baseMillis, c.time?.baseMillis)
        assertEquals(TimeBaseSource.MESSAGE_RECEIVED, c.time?.baseSource)
        assertEquals(baseMillis, c.evidence.messageReceivedAtMillis)
    }

    // ---- T2 单事项截止 ----

    @Test
    fun `T2 周五前交报告 是截止且不占用时间`() {
        val text = "周五前交报告"
        val drafts = listOf(draft("交报告", text, span(text, "交报告"), "周五前", span(text, "周五前")))

        val result = pipeline(drafts).process(message(text), nowMillis).completed()

        val c = result.commitments.single()
        assertTrue(c.time?.isDeadline == true)
        assertFalse("截止不占用时间", c.time?.occupiesTime == true)
        assertEquals(millis(2026, 11, 21, 0), c.time?.endMillis)
        assertFalse(c.needsConfirm)
    }

    // ---- T3 无时间表达 ----

    @Test
    fun `T3 没有时间表达 保持 null 且不产生 Issue`() {
        val text = "记得带伞"
        val drafts = listOf(draft("带伞", text, span(text, "带伞")))

        val result = pipeline(drafts).process(message(text), nowMillis).completed()

        val c = result.commitments.single()
        assertNull("不能把缺失伪装成 VAGUE", c.time)
        assertTrue(c.needsConfirm)
        assertTrue("无时间不是错误，不应有 Issue", result.issues.isEmpty())
    }

    // ---- T4 模糊时间 ----

    @Test
    fun `T4 尽快完成 保留 VAGUE 与原原因`() {
        val text = "尽快完成报告"
        val drafts = listOf(draft("完成报告", text, span(text, "完成报告"), "尽快", span(text, "尽快")))

        val result = pipeline(drafts).process(message(text), nowMillis).completed()

        val c = result.commitments.single()
        assertEquals(TimePrecision.VAGUE, c.time?.precision)
        assertTrue(c.needsConfirm)
    }

    // ---- T5 两事项各带时间 ----

    @Test
    fun `T5 两个事项各绑自己的时间`() {
        val text = "明天9点提交报告。后天15点完成演示。"
        val drafts = listOf(
            draft("提交报告", text, span(text, "提交报告"), "明天9点", span(text, "明天9点")),
            draft("完成演示", text, span(text, "完成演示"), "后天15点", span(text, "后天15点")),
        )

        val result = pipeline(drafts).process(message(text), nowMillis).completed()

        assertEquals(2, result.commitments.size)
        assertEquals(millis(2026, 11, 21, 9), result.commitments[0].time?.startMillis)
        assertEquals(millis(2026, 11, 22, 15), result.commitments[1].time?.startMillis)
        assertTrue(result.issues.isEmpty())
    }

    // ---- T6 一事项两时间 ----

    @Test
    fun `T6 一个事项两个候选时间 判为绑定歧义`() {
        val text = "明天上午9点或下午3点开会"
        val item = span(text, "开会")
        val drafts = listOf(
            draft("开会", text, item, "明天上午9点", span(text, "明天上午9点")),
            draft("开会", text, item, "下午3点", span(text, "下午3点")),
        )

        val result = pipeline(drafts).process(message(text), nowMillis).completed()

        val c = result.commitments.single()
        assertNull("歧义时不得给出确定时间", c.time)
        assertTrue(c.needsConfirm)
        assertTrue(result.issues.any { it.code == AssemblyIssueCode.AMBIGUOUS_BINDING })
    }

    // ---- T7 时间在前、事项在后 ----

    @Test
    fun `T7 时间在前也能正确绑定`() {
        val text = "明天9点开会"
        val drafts = listOf(draft("开会", text, span(text, "开会"), "明天9点", span(text, "明天9点")))

        val c = pipeline(drafts).process(message(text), nowMillis).completed().commitments.single()

        assertEquals("开会", c.what)
        assertEquals(millis(2026, 11, 21, 9), c.time?.startMillis)
    }

    // ---- T8 跨句不继承 ----

    @Test
    fun `T8 第二句不继承第一句的时间`() {
        val text = "明天9点开会。带材料。"
        val drafts = listOf(
            draft("开会", text, span(text, "开会"), "明天9点", span(text, "明天9点")),
            draft("带材料", text, span(text, "带材料")),
        )

        val result = pipeline(drafts).process(message(text), nowMillis).completed()

        assertEquals(2, result.commitments.size)
        assertNotNull(result.commitments[0].time)
        assertNull("第二句不得继承第一句的时间", result.commitments[1].time)
        assertTrue(result.commitments[1].needsConfirm)
    }

    @Test
    fun `T8b 时间与事项跨分句 不绑定且片段记为无主`() {
        val text = "明天9点开会。带材料。"
        val drafts = listOf(
            draft("带材料", text, span(text, "带材料"), "明天9点", span(text, "明天9点")),
        )

        val result = pipeline(drafts).process(message(text), nowMillis).completed()

        assertNull("跨句不得继承时间", result.commitments.single().time)
        assertTrue(
            "分句内只有时间没有事项，应记为 UNBOUND_TIME_SPAN",
            result.issues.any { it.code == AssemblyIssueCode.UNBOUND_TIME_SPAN },
        )
    }

    @Test
    fun `T11 时间片段与原文不一致 丢弃并报 INVALID_EXTRACTION`() {
        val text = "明天9点开会"
        val badSpan = TimeSpanDraft(
            timeText = "明天9点",
            quote = text,
            timeSpan = span(text, "开会"),
        )

        val result = pipelineOf(
            items = listOf(ItemDraft("开会", text, span(text, "开会"), 0.9f)),
            spans = listOf(badSpan),
        ).process(message(text), nowMillis).completed()

        // 事项本身合法 → 保留；坏片段丢弃并报错，不得因此伪造时间
        assertTrue(result.issues.any { it.code == AssemblyIssueCode.INVALID_EXTRACTION })
        assertNull(result.commitments.single().time)
        assertTrue(result.unboundSpans.contains(badSpan.timeSpan))
    }

    // ---- T9 / T10 夏令时 ----

    @Test
    fun `T9 夏令时重复时刻 保留候选且必须确认`() {
        val zone = "America/New_York"
        val text = "2026年11月1日 01:30 开会"
        val drafts = listOf(
            draft("开会", text, span(text, "开会"), "2026年11月1日 01:30", span(text, "2026年11月1日 01:30")),
        )

        val result = pipeline(drafts, deviceZone = zone)
            .process(message(text, at = millis(2026, 1, 15, 12, zone = zone)), nowMillis)
            .completed()

        val c = result.commitments.single()
        assertTrue("候选未选时不得视为确定", c.needsConfirm)
        assertEquals(ParseReason.DST_OVERLAP, result.timeDetails.getValue(c.id).reason)
        assertEquals("候选必须保留，不能只留主结果", 1, result.timeDetails.getValue(c.id).alternatives.size)
        assertEquals(TimePrecision.INSTANT, c.time?.precision)
    }

    @Test
    fun `T10 夏令时缺口 保持 VAGUE`() {
        val zone = "America/New_York"
        val text = "2026年3月8日 02:30 开会"
        val drafts = listOf(
            draft("开会", text, span(text, "开会"), "2026年3月8日 02:30", span(text, "2026年3月8日 02:30")),
        )

        val result = pipeline(drafts, deviceZone = zone)
            .process(message(text, at = millis(2026, 1, 15, 12, zone = zone)), nowMillis)
            .completed()

        val c = result.commitments.single()
        assertEquals(TimePrecision.VAGUE, c.time?.precision)
        assertEquals(ParseReason.DST_GAP, result.timeDetails.getValue(c.id).reason)
        assertTrue(c.needsConfirm)
    }

    // ---- T11 坏数据 ----

    @Test
    fun `T11b 证据不在原文中 丢弃草案`() {
        val text = "明天9点开会"
        val bad = draft("开会", "完全不相干的一句话", span(text, "开会"), "明天9点", span(text, "明天9点"))

        val result = pipeline(listOf(bad)).process(message(text), nowMillis).completed()

        assertTrue(result.commitments.isEmpty())
        assertTrue(result.issues.any { it.code == AssemblyIssueCode.INVALID_EXTRACTION })
    }

    // ---- T12 / T14 / T16 幂等与时区变化 ----

    @Test
    fun `T12 同一消息装配两次 只产一条并记为重复`() {
        val text = "明天9点开会"
        val drafts = listOf(draft("开会", text, span(text, "开会"), "明天9点", span(text, "明天9点")))
        val index = InMemoryIdentityIndex()
        val p = pipeline(drafts, assembler = CommitmentAssembler(identityIndex = index))

        val first = p.process(message(text), nowMillis).completed()
        val second = p.process(message(text), nowMillis).completed()

        assertEquals(1, first.commitments.size)
        assertTrue(second.commitments.isEmpty())
        assertTrue(second.notices.any { it.code == AssemblyNoticeCode.DUPLICATE_IGNORED })
    }

    @Test
    fun `T14 设备时区变化后重放旧消息 结果不变`() {
        val text = "明天9点开会"
        val drafts = listOf(draft("开会", text, span(text, "开会"), "明天9点", span(text, "明天9点")))
        val index = InMemoryIdentityIndex()
        val assembler = CommitmentAssembler(identityIndex = index)

        val first = pipeline(drafts, assembler = assembler).process(message(text), nowMillis).completed()
        val originalStart = first.commitments.single().time?.startMillis

        val replay = pipeline(drafts, deviceZone = "UTC", assembler = assembler)
            .process(message(text), nowMillis).completed()

        assertTrue("重放必须被去重", replay.commitments.isEmpty())
        assertTrue(replay.notices.any { it.code == AssemblyNoticeCode.DUPLICATE_IGNORED })
        assertEquals("旧结果不得被重算", originalStart, first.commitments.single().time?.startMillis)
    }

    @Test
    fun `T15 不同会话相同文本 不合并`() {
        val text = "明天9点开会"
        val drafts = listOf(draft("开会", text, span(text, "开会"), "明天9点", span(text, "明天9点")))
        val assembler = CommitmentAssembler()
        val p = pipeline(drafts, assembler = assembler)

        val a = p.process(message(text, id = "m-a", conversation = "conv-a"), nowMillis).completed()
        val b = p.process(message(text, id = "m-b", conversation = "conv-b"), nowMillis).completed()

        assertEquals(1, a.commitments.size)
        assertEquals("不同会话不得合并", 1, b.commitments.size)
        assertTrue(a.commitments.single().id != b.commitments.single().id)
    }

    @Test
    fun `T16 同会话不同消息 各自独立`() {
        val text1 = "明天9点开会"
        val text2 = "明天9点开评审会"
        val assembler = CommitmentAssembler()
        val drafts1 = listOf(draft("开会", text1, span(text1, "开会"), "明天9点", span(text1, "明天9点")))
        val drafts2 = listOf(draft("开评审会", text2, span(text2, "开评审会"), "明天9点", span(text2, "明天9点")))

        val a = pipeline(drafts1, assembler = assembler).process(message(text1, id = "m-1"), nowMillis).completed()
        val b = pipeline(drafts2, assembler = assembler).process(message(text2, id = "m-2"), nowMillis).completed()

        assertEquals(1, a.commitments.size)
        assertEquals(1, b.commitments.size)
    }

    // ---- T17 身份冲突 ----

    @Test
    fun `T17 哈希相同但身份元组不同 判为身份冲突且不落库`() {
        val text1 = "明天9点开会"
        val text2 = "后天15点讨论"
        val drafts1 = listOf(draft("开会", text1, span(text1, "开会"), "明天9点", span(text1, "明天9点")))
        val drafts2 = listOf(draft("讨论", text2, span(text2, "讨论"), "后天15点", span(text2, "后天15点")))
        val colliding = CommitmentAssembler(hasher = { "forced-collision" })

        val first = pipeline(drafts1, assembler = colliding).process(message(text1, id = "m-1"), nowMillis).completed()
        val second = pipeline(drafts2, assembler = colliding).process(message(text2, id = "m-2"), nowMillis).completed()

        assertEquals(1, first.commitments.size)
        assertTrue("冲突项不得落库", second.commitments.isEmpty())
        assertTrue(second.issues.any { it.code == AssemblyIssueCode.IDENTITY_COLLISION })
    }

    // ---- T18 弱身份 ----

    @Test
    fun `T18 会话标识缺失 降级为弱身份并提示`() {
        val text = "明天9点开会"
        val drafts = listOf(draft("开会", text, span(text, "开会"), "明天9点", span(text, "明天9点")))
        val p = pipeline(drafts)

        val first = p.process(message(text, conversation = null), nowMillis).completed()
        val second = p.process(message(text, conversation = null), nowMillis).completed()

        assertTrue(first.notices.any { it.code == AssemblyNoticeCode.WEAK_IDENTITY })
        assertEquals(1, first.commitments.size)
        assertTrue("同一消息重放仍应去重", second.commitments.isEmpty())
    }

    // ---- T13 时区失败：装配前的独立结果 ----

    @Test
    fun `T13 时区不可用时 不抽取不解析不产承诺`() {
        var extractorCalled = false
        val pipeline = AssemblyPipeline(
            zoneResolver = ZoneResolver { null },
            extractor = DraftExtractor {
                extractorCalled = true
                emptyList()
            },
        )

        val result = pipeline.process(message("明天9点开会"), nowMillis)

        assertEquals(AssemblyRunResult.ZoneUnavailable(ZoneFailureReason.DEVICE_ZONE_UNAVAILABLE), result)
        assertFalse("时区失败时不得进入抽取", extractorCalled)
    }

    @Test
    fun `T13b 用户覆盖无效时 不回退设备时区`() {
        val pipeline = AssemblyPipeline(ZoneResolver { "Asia/Shanghai" }, DraftExtractor { emptyList() })

        val result = pipeline.process(message("明天9点开会"), nowMillis, userZoneOverride = "Mars/Olympus")

        assertEquals(AssemblyRunResult.ZoneUnavailable(ZoneFailureReason.USER_OVERRIDE_INVALID), result)
    }
}
