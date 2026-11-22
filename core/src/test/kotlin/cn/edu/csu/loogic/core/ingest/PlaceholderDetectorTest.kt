package cn.edu.csu.loogic.core.ingest

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceholderDetectorTest {

    @Test
    fun `常见占位文本被识别`() {
        val placeholders = listOf(
            "你收到一条新消息",
            "你收到1条新消息",
            "3条新消息",
            "1 条新消息",
            "[图片]",
            "[视频]",
            "[语音]",
            "[文件]",
            "[链接]",
            "[表情]",
            "[动画表情]",
            "[转账]",
            "[红包]",
            "12",
            "  ",
        )
        placeholders.forEach { text ->
            assertTrue("应识别为占位：$text", PlaceholderDetector.isPlaceholder(text))
        }
    }

    @Test
    fun `正常消息不被误判`() {
        val real = listOf(
            "周五前把报告发你",
            "下周三下午三点在图书馆见",
            "我把文件放群里了，你看下",
            "明天9点开会",
            "[急] 周五前给我",
            "2026年11月25日交材料",
        )
        real.forEach { text ->
            assertFalse("不应识别为占位：$text", PlaceholderDetector.isPlaceholder(text))
        }
    }

    @Test
    fun `省略号结尾视为可能被截断`() {
        assertTrue(PlaceholderDetector.looksTruncated("周五前把报告发你…"))
        assertTrue(PlaceholderDetector.looksTruncated("我明天上午..."))
        assertFalse(PlaceholderDetector.looksTruncated("周五前把报告发你"))
    }
}
