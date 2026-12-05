package cn.edu.csu.loogic.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用户输入长度约束：边界内可保存、超限拒绝、空文本交给空校验处理。 */
class UserInputPolicyTest {

    @Test
    fun `未超过上限的文本可保存`() {
        assertFalse(UserInputPolicy.exceedsLimit("明天下午三点开会"))
        assertFalse(UserInputPolicy.exceedsLimit("a".repeat(UserInputPolicy.MAX_TEXT_LENGTH)))
    }

    @Test
    fun `超过上限的文本被拒绝`() {
        assertTrue(UserInputPolicy.exceedsLimit("a".repeat(UserInputPolicy.MAX_TEXT_LENGTH + 1)))
    }

    @Test
    fun `空文本不算超限由空校验处理`() {
        assertFalse(UserInputPolicy.exceedsLimit(""))
    }
}
