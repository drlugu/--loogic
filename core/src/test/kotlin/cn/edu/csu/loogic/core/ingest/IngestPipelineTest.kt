package cn.edu.csu.loogic.core.ingest

import cn.edu.csu.loogic.core.model.IngestChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IngestPipelineTest {

    private val pipeline = IngestPipeline()

    private val now = 1_764_000_000_000L
    private val wechat = "com.tencent.mm"

    private fun context(
        allowed: Set<String> = setOf(wechat),
        captureEnabled: Boolean = true,
        nowMillis: Long = now,
        ownPackage: String? = "cn.edu.csu.loogic",
    ) = IngestContext(
        captureEnabled = captureEnabled,
        allowedPackages = allowed,
        nowMillis = nowMillis,
        ownPackage = ownPackage,
    )

    private fun payload(
        text: String? = null,
        bigText: String? = null,
        subText: String? = null,
        lines: List<String> = emptyList(),
        messages: List<ChatMessage> = emptyList(),
        isGroupSummary: Boolean = false,
        postedAtMillis: Long = now - 1_000L,
        pkg: String = wechat,
        title: String = "张三",
        key: String = "conv-1",
        channel: IngestChannel = IngestChannel.NOTIFICATION,
    ) = NotificationPayload(
        sourcePackage = pkg,
        conversationKey = key,
        conversationTitle = title,
        postedAtMillis = postedAtMillis,
        channel = channel,
        text = text,
        bigText = bigText,
        subText = subText,
        lines = lines,
        messages = messages,
        isGroupSummary = isGroupSummary,
    )

    @Test
    fun `单条文本被接收并保留来源信息`() {
        val result = pipeline.process(payload(text = "周五前把报告发你"), context())

        assertEquals(1, result.accepted.size)
        assertTrue(result.rejections.isEmpty())

        val message = result.accepted.single()
        assertEquals(wechat, message.sourcePackage)
        assertEquals("张三", message.conversationTitle)
        assertEquals("周五前把报告发你", message.text)
        assertEquals(IngestChannel.NOTIFICATION, message.channel)
        assertTrue(message.contentComplete)
        assertEquals(0.90f * 0.95f, message.confidence, 0.0001f)
        assertEquals(now, message.capturedAtMillis)
    }

    @Test
    fun `bigText 优先于 text`() {
        val result = pipeline.process(
            payload(text = "周五前把...", bigText = "周五前把报告发你，别忘了附上数据"),
            context(),
        )

        assertEquals("周五前把报告发你，别忘了附上数据", result.accepted.single().text)
    }

    @Test
    fun `text 缺失时回退到 subText`() {
        val result = pipeline.process(payload(subText = "下午三点图书馆见"), context())

        assertEquals("下午三点图书馆见", result.accepted.single().text)
    }

    @Test
    fun `聊天消息逐条拆出并保留发送者`() {
        val result = pipeline.process(
            payload(
                title = "项目组(5)",
                messages = listOf(
                    ChatMessage(sender = "张三", text = "周五前把报告发你", timestampMillis = now - 30_000L),
                    ChatMessage(sender = "李四", text = "好，我周三前给初稿", timestampMillis = now - 20_000L),
                ),
            ),
            context(),
        )

        assertEquals(2, result.accepted.size)
        assertEquals(listOf("张三", "李四"), result.accepted.map { it.sender })
        assertEquals("周五前把报告发你", result.accepted[0].text)
        assertEquals(now - 30_000L, result.accepted[0].receivedAtMillis)
        assertEquals(0.90f, result.accepted[0].confidence, 0.0001f)
    }

    @Test
    fun `一条通知最多拆出指定条数并取最新`() {
        val many = (1..10).map {
            ChatMessage(sender = "张三", text = "消息$it", timestampMillis = now - (10L - it) * 1_000L)
        }
        val result = pipeline.process(
            payload(messages = many),
            context().copy(maxMessagesPerNotification = 3),
        )

        assertEquals(3, result.accepted.size)
        assertEquals(listOf("消息8", "消息9", "消息10"), result.accepted.map { it.text })
    }

    @Test
    fun `InboxStyle 多行各成一条消息`() {
        val result = pipeline.process(
            payload(lines = listOf("张三: 周五见", "李四: 收到")),
            context(),
        )

        assertEquals(2, result.accepted.size)
        assertEquals(listOf("张三: 周五见", "李四: 收到"), result.accepted.map { it.text })
    }

    @Test
    fun `群聊汇总通知被丢弃`() {
        val result = pipeline.process(
            payload(text = "3 条新消息", isGroupSummary = true),
            context(),
        )

        assertTrue(result.accepted.isEmpty())
        assertEquals(RejectReason.GROUP_SUMMARY, result.rejections.single().reason)
    }

    @Test
    fun `占位文本被丢弃并记录原因`() {
        val cases = listOf("你收到一条新消息", "3条新消息", "[图片]", "[文件]", "对方正在输入...")
        for (text in cases) {
            val result = pipeline.process(payload(text = text), context())
            assertTrue("应丢弃：$text", result.accepted.isEmpty())
            assertEquals("应丢弃：$text", RejectReason.PLACEHOLDER, result.rejections.single().reason)
        }
    }

    @Test
    fun `空白内容被丢弃`() {
        val result = pipeline.process(payload(text = "   "), context())

        assertTrue(result.accepted.isEmpty())
        assertEquals(RejectReason.EMPTY_CONTENT, result.rejections.single().reason)
    }

    @Test
    fun `不在允许列表的应用被丢弃`() {
        val result = pipeline.process(payload(text = "周五见", pkg = "com.example.other"), context())

        assertTrue(result.accepted.isEmpty())
        assertEquals(RejectReason.PACKAGE_NOT_ALLOWED, result.rejections.single().reason)
    }

    @Test
    fun `允许列表为空时什么都不采`() {
        val result = pipeline.process(payload(text = "周五见"), context(allowed = emptySet()))

        assertTrue(result.accepted.isEmpty())
        assertEquals(RejectReason.PACKAGE_NOT_ALLOWED, result.rejections.single().reason)
    }

    @Test
    fun `采集开关关闭时直接拒绝`() {
        val result = pipeline.process(payload(text = "周五见"), context(captureEnabled = false))

        assertTrue(result.accepted.isEmpty())
        assertEquals(RejectReason.CAPTURE_DISABLED, result.rejections.single().reason)
    }

    @Test
    fun `自身应用的通知被当作回声丢弃`() {
        val result = pipeline.process(
            payload(text = "应诺：明天有 2 项承诺", pkg = "cn.edu.csu.loogic"),
            context(allowed = setOf("cn.edu.csu.loogic")),
        )

        assertTrue(result.accepted.isEmpty())
        assertEquals(RejectReason.SELF_ECHO, result.rejections.single().reason)
    }

    @Test
    fun `超出时效窗口的历史通知被丢弃`() {
        val result = pipeline.process(
            payload(text = "很久以前的消息", postedAtMillis = now - IngestContext.DEFAULT_MAX_AGE_MILLIS - 1),
            context(),
        )

        assertTrue(result.accepted.isEmpty())
        assertEquals(RejectReason.TOO_OLD, result.rejections.single().reason)
    }

    @Test
    fun `恰好在时效边界内的通知被接收`() {
        val result = pipeline.process(
            payload(text = "刚到的消息", postedAtMillis = now - IngestContext.DEFAULT_MAX_AGE_MILLIS + 1),
            context(),
        )

        assertEquals(1, result.accepted.size)
    }

    @Test
    fun `消息自带时间戳时优先于通知投递时间`() {
        val result = pipeline.process(
            payload(
                messages = listOf(ChatMessage("张三", "明天见", now - 45_000L)),
                postedAtMillis = now - 5_000L,
            ),
            context(),
        )

        assertEquals(now - 45_000L, result.accepted.single().receivedAtMillis)
    }

    @Test
    fun `通知投递时间在未来时收敛到当前时间`() {
        val result = pipeline.process(
            payload(text = "明天见", postedAtMillis = now + 3_600_000L),
            context(),
        )

        assertEquals(1, result.accepted.size)
        assertEquals("未来时间戳必须收敛到 now，避免永远最新/清理不掉", now, result.accepted.single().receivedAtMillis)
    }

    @Test
    fun `消息自带时间戳在未来时也收敛到当前时间`() {
        val result = pipeline.process(
            payload(messages = listOf(ChatMessage("张三", "明天见", now + 600_000L))),
            context(),
        )

        assertEquals(1, result.accepted.size)
        assertEquals(now, result.accepted.single().receivedAtMillis)
    }

    @Test
    fun `被截断的文本标记为内容不完整并降低可信度`() {
        val result = pipeline.process(payload(text = "周五前把报告发你…"), context())

        val message = result.accepted.single()
        assertFalse(message.contentComplete)
        assertEquals(0.90f * 0.45f * 0.95f, message.confidence, 0.0001f)
    }

    @Test
    fun `同一分钟内的重复通知只产生同一个 ID`() {
        val first = pipeline.process(payload(text = "周五前把报告发你"), context())
        val second = pipeline.process(
            payload(text = "周五前把报告发你", postedAtMillis = now - 40_000L),
            context(),
        )

        assertEquals(first.accepted.single().id, second.accepted.single().id)
    }

    @Test
    fun `可信度低于阈值的消息需要用户确认`() {
        val truncated = pipeline.process(payload(text = "周五前把..."), context())
        assertTrue(Confidence.needsConfirm(truncated.accepted.single().confidence))

        val normal = pipeline.process(
            payload(messages = listOf(ChatMessage("张三", "周五见", now - 1_000L))),
            context(),
        )
        assertFalse(Confidence.needsConfirm(normal.accepted.single().confidence))
    }
}
