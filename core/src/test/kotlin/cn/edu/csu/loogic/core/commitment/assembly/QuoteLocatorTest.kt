package cn.edu.csu.loogic.core.commitment.assembly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 引文定位：只做精确子串匹配；唯一才可信，多次匹配不可信。 */
class QuoteLocatorTest {

    @Test
    fun `唯一匹配返回准确位置`() {
        val text = "明天9点开会"

        assertEquals(QuoteLocation.Unique(TextSpan(4, 6)), QuoteLocator.locate(text, "开会"))
    }

    @Test
    fun `多次匹配不返回位置`() {
        val text = "明天9点开会。明天9点开会。"

        val location = QuoteLocator.locate(text, "明天9点开会")

        assertEquals(QuoteLocation.Multiple(2), location)
    }

    @Test
    fun `找不到时返回 NotFound`() {
        assertEquals(QuoteLocation.NotFound, QuoteLocator.locate("明天9点开会", "后天"))
    }

    @Test
    fun `重叠出现也算多次匹配`() {
        val text = "aaa"

        assertEquals(QuoteLocation.Multiple(2), QuoteLocator.locate(text, "aa"))
    }

    @Test
    fun `空引文不定位`() {
        assertEquals(QuoteLocation.NotFound, QuoteLocator.locate("明天9点开会", ""))
    }

    @Test
    fun `不做 Unicode 规范化匹配`() {
        val composed = "caf\u00E9 明天9点开会"      // é 单码点（NFC）
        val decomposed = "cafe\u0301"                // e + 组合重音（NFD）

        assertTrue(QuoteLocator.locate(composed, "开会") is QuoteLocation.Unique)
        assertEquals(
            "NFC 原文不应匹配 NFD 引文",
            QuoteLocation.NotFound,
            QuoteLocator.locate(composed, "$decomposed 明天9点开会"),
        )
    }
}
