package cn.edu.csu.loogic.core.ingest

import cn.edu.csu.loogic.core.model.IngestChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 双通道（通知监听 + 无障碍补全）去重边界。
 *
 * 消息 ID 由「来源包名 + 会话 + 发送者 + 归一化文本 + 分钟桶」决定，不含通道字段：
 * - 同一分钟从两条通道各收到一次 → ID 相同，数据库幂等去重；
 * - 两条通道的时间戳跨了分钟桶边界 → ID 不同（罕见边界，属于已知取舍，写测试固定行为，
 *   避免有人误以为"通道名没进 ID 就是永久去重"）。
 */
class IngestPipelineDualChannelTest {

    private val pipeline = IngestPipeline()
    private val base = 1_764_000_000_000L
    private val context = IngestContext(
        captureEnabled = true,
        allowedPackages = setOf("com.tencent.mm"),
        nowMillis = base + 1_000L,
    )

    private fun payload(channel: IngestChannel, postedAtMillis: Long = base): NotificationPayload =
        NotificationPayload(
            sourcePackage = "com.tencent.mm",
            conversationKey = "conv-1",
            conversationTitle = "张三",
            postedAtMillis = postedAtMillis,
            channel = channel,
            text = "明天9点开会",
        )

    @Test
    fun `同一分钟双通道得到相同内容指纹`() {
        val viaNotification = pipeline.process(payload(IngestChannel.NOTIFICATION), context)
        val viaAccessibility = pipeline.process(payload(IngestChannel.ACCESSIBILITY), context)

        assertEquals(
            viaNotification.accepted.single().id,
            viaAccessibility.accepted.single().id,
        )
    }

    @Test
    fun `跨分钟桶的双通道消息会得到不同指纹`() {
        val earlier = pipeline.process(payload(IngestChannel.NOTIFICATION, base), context)
        val laterContext = context.copy(nowMillis = base + 61_000L)
        val later = pipeline.process(
            payload(IngestChannel.ACCESSIBILITY, base + MessageIdFactory.DEFAULT_BUCKET_MILLIS),
            laterContext,
        )

        assertNotEquals(
            earlier.accepted.single().id,
            later.accepted.single().id,
        )
    }
}
