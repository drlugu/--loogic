package cn.edu.csu.loogic.app

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import cn.edu.csu.loogic.app.data.MessagePrivacy
import cn.edu.csu.loogic.app.databinding.ItemMessageBinding
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.core.model.RawMessage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 自检页消息条目的隐私遮挡展示。
 *
 * 这条链路负责「截图/演示时原文、会话名、发送者都不出现在屏幕上」，
 * 只在纯逻辑层测 `MessagePrivacy` 不够——必须验证 View 上真正显示的是遮挡后的文本。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageAdapterTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun message(
        sender: String? = "张三",
        text: String = "明天下午三点开会，材料我带",
        contentComplete: Boolean = true,
    ) = RawMessage(
        id = "m-1",
        sourcePackage = "com.tencent.mm",
        conversationKey = "conv-1",
        conversationTitle = "三人小组",
        sender = sender,
        text = text,
        receivedAtMillis = 1_764_000_000_000L,
        capturedAtMillis = 1_764_000_000_500L,
        channel = IngestChannel.NOTIFICATION,
        confidence = 0.9f,
        contentComplete = contentComplete,
    )

    private fun bind(message: RawMessage, hideText: Boolean): ItemMessageBinding {
        // item 布局里有 MaterialCardView，必须用应用主题上下文才能 inflate
        val themed = ContextThemeWrapper(context, R.style.Theme_Loogic)
        val binding = ItemMessageBinding.inflate(LayoutInflater.from(themed))
        MessageAdapter.MessageViewHolder(binding).bind(message, hideText)
        return binding
    }

    @Test
    fun `不遮挡时显示原文与会话名`() {
        val saved = message()

        val binding = bind(saved, hideText = false)

        assertEquals(saved.text, binding.textBody.text.toString())
        assertEquals(saved.conversationTitle, binding.textConversation.text.toString())
        assertEquals("张三", binding.textSender.text.toString())
        assertEquals(View.GONE, binding.textIncomplete.visibility)
    }

    @Test
    fun `遮挡时原文会话名与发送者都不显示`() {
        val saved = message()

        val binding = bind(saved, hideText = true)

        assertEquals(MessagePrivacy.preview(saved.text, hide = true), binding.textBody.text.toString())
        assertEquals("会话已遮挡", binding.textConversation.text.toString())
        assertEquals("发送者已遮挡", binding.textSender.text.toString())
        // 原始文本绝不能出现在任何 View 上
        assertEquals(false, binding.textBody.text.toString().contains("开会"))
    }

    @Test
    fun `内容被裁剪时显示提示 完整时不显示`() {
        assertEquals(View.VISIBLE, bind(message(contentComplete = false), hideText = false).textIncomplete.visibility)
        assertEquals(View.GONE, bind(message(contentComplete = true), hideText = false).textIncomplete.visibility)
    }
}
