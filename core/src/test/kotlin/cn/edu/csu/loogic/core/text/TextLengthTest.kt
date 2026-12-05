package cn.edu.csu.loogic.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

/** 文本长度口径：按用户感知字符（码点）统计，emoji 代理对算 1 个。 */
class TextLengthTest {

    @Test
    fun `ASCII 与中文按码点统计`() {
        assertEquals(0, TextLength.codePoints(""))
        assertEquals(3, TextLength.codePoints("abc"))
        assertEquals(4, TextLength.codePoints("明天开会"))
    }

    @Test
    fun `emoji 代理对按一个字符统计`() {
        val emoji = "😀"

        assertEquals("UTF-16 里 length 是 2", 2, emoji.length)
        assertEquals(1, TextLength.codePoints(emoji))
        assertEquals("混合文本：1 个 emoji + 2 个汉字 = 3", 3, TextLength.codePoints(emoji + "开会"))
    }
}
