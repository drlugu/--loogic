package cn.edu.csu.loogic.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 原文遮挡策略：关闭时原样展示，开启时只保留长度信息。 */
class MessagePrivacyTest {

    @Test
    fun `未开启遮挡时原样返回`() {
        assertEquals("明天下午三点开会", MessagePrivacy.preview("明天下午三点开会", hide = false))
    }

    @Test
    fun `开启遮挡时隐藏内容只保留长度`() {
        val masked = MessagePrivacy.preview("明天下午三点开会", hide = true)

        assertFalse("遮挡后不得包含原文", masked.contains("明天"))
        assertEquals("••••••（8 字，已遮挡）", masked)
    }

    @Test
    fun `开启遮挡时会话名与发送者也被隐藏`() {
        assertEquals("会话已遮挡", MessagePrivacy.conversationTitle("项目群", hide = true))
        assertEquals("发送者已遮挡", MessagePrivacy.sender("张三", hide = true, unknownLabel = "未知"))
    }

    @Test
    fun `未开启遮挡时保留会话名与发送者`() {
        assertEquals("项目群", MessagePrivacy.conversationTitle("项目群", hide = false))
        assertEquals("张三", MessagePrivacy.sender("张三", hide = false, unknownLabel = "未知"))
        assertEquals("未知", MessagePrivacy.sender(null, hide = false, unknownLabel = "未知"))
    }

    @Test
    fun `emoji 按用户感知字数统计而不是 utf-16 长度`() {
        val masked = MessagePrivacy.preview("😀", hide = true)

        assertTrue("emoji 应算 1 个字，实际：$masked", masked.contains("1 字"))
        assertFalse("不应按 UTF-16 长度算成 2 字：$masked", masked.contains("2 字"))
    }
}
