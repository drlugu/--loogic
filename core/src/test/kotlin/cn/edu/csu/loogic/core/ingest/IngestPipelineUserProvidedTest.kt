package cn.edu.csu.loogic.core.ingest

import cn.edu.csu.loogic.core.model.IngestChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用户主动交出文本（分享 / 粘贴）的规则。
 * 与通知路径的关键差别：不受来源白名单限制，但依然要过占位与空白校验。
 */
class IngestPipelineUserProvidedTest {

    private val pipeline = IngestPipeline()
    private val now = 1_764_000_000_000L

    private fun context() = IngestContext(
        captureEnabled = false,
        allowedPackages = emptySet(),
        nowMillis = now,
        ownPackage = "cn.edu.csu.loogic",
    )

    @Test
    fun `不受允许列表与采集开关限制`() {
        val result = pipeline.processUserProvided(
            text = "周五前把报告发你",
            channel = IngestChannel.SHARE,
            context = context(),
        )

        assertEquals(1, result.accepted.size)
        assertTrue(result.rejections.isEmpty())
        assertEquals(IngestChannel.SHARE, result.accepted.single().channel)
        assertEquals(1.0f * 0.95f, result.accepted.single().confidence, 0.0001f)
    }

    @Test
    fun `空白输入被拒绝`() {
        val result = pipeline.processUserProvided("   ", IngestChannel.MANUAL, context())

        assertTrue(result.accepted.isEmpty())
        assertEquals(RejectReason.EMPTY_CONTENT, result.rejections.single().reason)
    }

    @Test
    fun `占位文本被拒绝`() {
        val result = pipeline.processUserProvided("[图片]", IngestChannel.MANUAL, context())

        assertTrue(result.accepted.isEmpty())
        assertEquals(RejectReason.PLACEHOLDER, result.rejections.single().reason)
    }

    @Test
    fun `手动录入使用独立来源标识与会话名`() {
        val result = pipeline.processUserProvided(
            text = "下周三下午三点在图书馆",
            channel = IngestChannel.MANUAL,
            context = context(),
            conversationTitle = "手动录入",
        )

        val message = result.accepted.single()
        assertEquals(IngestPipeline.USER_PROVIDED_SOURCE, message.sourcePackage)
        assertEquals("手动录入", message.conversationTitle)
        assertEquals(now, message.receivedAtMillis)
        assertTrue(message.contentComplete)
    }

    @Test
    fun `同一段文字连点两次保存不会产生两条`() {
        val first = pipeline.processUserProvided("周五见", IngestChannel.MANUAL, context())
        val second = pipeline.processUserProvided("周五见", IngestChannel.MANUAL, context())

        assertEquals(first.accepted.single().id, second.accepted.single().id)
        assertFalse(first.accepted.single().id.isEmpty())
    }
}
