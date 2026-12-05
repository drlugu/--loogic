package cn.edu.csu.loogic.app.ingest

import android.app.Notification
import android.content.Context
import android.os.Bundle
import android.os.Parcelable
import cn.edu.csu.loogic.core.ingest.NotificationPayload
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.ingest.platform.NotificationPayloadFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 通知载荷解析（M1 平台层）的 JVM 测试。
 *
 * 这一层此前完全没有测试：标题/会话名优先级、多行与逐条消息解析、sender 类型兼容
 * （CharSequence vs Person Bundle）、分组汇总标记、会话稳定标识，都是容易踩坑且出错后
 * 静默丢数据的点，用 Robolectric 构造真实 Notification 来固定行为。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationPayloadFactoryTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun payload(
        builder: Notification.Builder,
        packageName: String = "com.tencent.mm",
        tag: String? = null,
        key: String? = null,
    ): NotificationPayload? = NotificationPayloadFactory.from(
        packageName = packageName,
        notification = builder.build(),
        postedAtMillis = POSTED_AT,
        tag = tag,
        key = key,
        channel = IngestChannel.NOTIFICATION,
    )

    @Test
    fun `优先会话标题并读取正文多行与副标题`() {
        val extras = Bundle().apply {
            putCharSequence(Notification.EXTRA_TITLE, "张三")
            putCharSequence(Notification.EXTRA_CONVERSATION_TITLE, "三人小组")
            putCharSequence(Notification.EXTRA_TEXT, "简略正文")
            putCharSequence(Notification.EXTRA_BIG_TEXT, "完整正文")
            putCharSequence(Notification.EXTRA_SUB_TEXT, "副标题")
            putCharSequenceArray(Notification.EXTRA_TEXT_LINES, arrayOf("第一行", "第二行", " "))
        }

        val payload = requireNotNull(payload(Notification.Builder(context, CHANNEL_ID).addExtras(extras)))

        assertEquals("三人小组", payload.conversationTitle)
        assertEquals("简略正文", payload.text)
        assertEquals("完整正文", payload.bigText)
        assertEquals("副标题", payload.subText)
        assertEquals(listOf("第一行", "第二行"), payload.lines)
        assertEquals(POSTED_AT, payload.postedAtMillis)
        assertEquals(IngestChannel.NOTIFICATION, payload.channel)
    }

    @Test
    fun `没有会话标题时退回通知标题`() {
        val extras = Bundle().apply {
            putCharSequence(Notification.EXTRA_TITLE, "张三")
        }

        val payload = requireNotNull(payload(Notification.Builder(context, CHANNEL_ID).addExtras(extras)))

        assertEquals("张三", payload.conversationTitle)
    }

    @Test
    fun `逐条消息兼容两种 sender 类型并过滤空正文`() {
        val textSender = Bundle().apply {
            putCharSequence("text", "明天9点开会")
            putCharSequence("sender", "李四")
            putLong("time", 1_700_000_000_000L)
        }
        val personSender = Bundle().apply {
            putCharSequence("text", "收到")
            putParcelable("sender", Bundle().apply { putCharSequence("name", "王五") })
        }
        val blankBody = Bundle().apply { putCharSequence("text", "   ") }
        val extras = Bundle().apply {
            putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf<Parcelable>(textSender, personSender, blankBody))
        }

        val payload = requireNotNull(payload(Notification.Builder(context, CHANNEL_ID).addExtras(extras)))

        assertEquals(2, payload.messages.size)
        assertEquals("李四", payload.messages[0].sender)
        assertEquals("明天9点开会", payload.messages[0].text)
        assertEquals(1_700_000_000_000L, payload.messages[0].timestampMillis)
        assertEquals("王五", payload.messages[1].sender)
        assertNull(payload.messages[1].timestampMillis)
    }

    @Test
    fun `分组汇总与常驻通知标记被透传`() {
        val summary = requireNotNull(payload(Notification.Builder(context, CHANNEL_ID).setGroupSummary(true)))
        assertTrue(summary.isGroupSummary)
        assertFalse(summary.isOngoing)

        val ongoing = requireNotNull(payload(Notification.Builder(context, CHANNEL_ID).setOngoing(true)))
        assertTrue(ongoing.isOngoing)
        assertFalse(ongoing.isGroupSummary)
    }

    @Test
    fun `会话标识优先 tag 再 group 再 key`() {
        assertEquals(
            "tag-1",
            requireNotNull(
                payload(Notification.Builder(context, CHANNEL_ID), tag = "tag-1", key = "com.tencent.mm|1|tag-from-key|100|1"),
            ).conversationKey,
        )

        val grouped = Notification.Builder(context, CHANNEL_ID).setGroup("group-1")
        assertEquals(
            "group-1",
            requireNotNull(payload(grouped, key = "com.tencent.mm|1|tag-from-key|100|1")).conversationKey,
        )
    }

    @Test
    fun `会话标识可从 key 中解析 tag，无 tag 时不回退通知 id`() {
        assertEquals(
            "chat-abc",
            requireNotNull(payload(Notification.Builder(context, CHANNEL_ID), key = "com.tencent.mm|12|chat-abc|100|1")).conversationKey,
        )
        // 无 tag、无标题时退回包名（而不是随消息变化的通知 id）
        assertEquals(
            "com.tencent.mm",
            requireNotNull(payload(Notification.Builder(context, CHANNEL_ID), key = "com.tencent.mm|12||100|1")).conversationKey,
        )
    }

    @Test
    fun `同一会话的不同通知 id 不会把会话拆开`() {
        fun keyWithTitle(): String {
            val extras = Bundle().apply { putCharSequence(Notification.EXTRA_TITLE, "项目群") }
            return requireNotNull(
                payload(Notification.Builder(context, CHANNEL_ID).addExtras(extras), key = "com.tencent.mm|12||100|1"),
            ).conversationKey
        }

        // 同一标题、不同通知 id（key 的 id 段不同）应得到同一个会话标识
        val extras = Bundle().apply { putCharSequence(Notification.EXTRA_TITLE, "项目群") }
        val first = requireNotNull(
            payload(Notification.Builder(context, CHANNEL_ID).addExtras(extras), key = "com.tencent.mm|12||100|1"),
        ).conversationKey
        val second = requireNotNull(
            payload(Notification.Builder(context, CHANNEL_ID).addExtras(extras), key = "com.tencent.mm|99||100|1"),
        ).conversationKey

        assertEquals("项目群", first)
        assertEquals("项目群", first, second)
    }

    @Test
    fun `包名为空返回 null`() {
        assertNull(
            NotificationPayloadFactory.from(
                packageName = "",
                notification = Notification.Builder(context, CHANNEL_ID).build(),
                postedAtMillis = POSTED_AT,
                channel = IngestChannel.NOTIFICATION,
            ),
        )
    }

    private companion object {
        const val POSTED_AT = 1_700_000_500_000L
        const val CHANNEL_ID = "test_channel"
    }
}
