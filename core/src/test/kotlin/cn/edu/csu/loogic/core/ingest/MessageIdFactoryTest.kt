package cn.edu.csu.loogic.core.ingest

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageIdFactoryTest {

    private val now = 1_764_000_000_000L

    @Test
    fun `同一分钟同一内容得到相同 ID`() {
        val a = MessageIdFactory.forMessage("com.tencent.mm", "conv", "张三", "周五见", now)
        val b = MessageIdFactory.forMessage(
            "com.tencent.mm", "conv", "张三", "周五见",
            now + MessageIdFactory.DEFAULT_BUCKET_MILLIS - 1,
        )
        assertEquals(a, b)
    }

    @Test
    fun `跨时间桶得到不同 ID`() {
        val a = MessageIdFactory.forMessage("com.tencent.mm", "conv", "张三", "周五见", now)
        val b = MessageIdFactory.forMessage(
            "com.tencent.mm", "conv", "张三", "周五见",
            now + MessageIdFactory.DEFAULT_BUCKET_MILLIS,
        )
        assertNotEquals(a, b)
    }

    @Test
    fun `空白差异不影响 ID`() {
        val a = MessageIdFactory.forMessage("com.tencent.mm", "conv", "张三", "周五前  把报告发你", now)
        val b = MessageIdFactory.forMessage("com.tencent.mm", "conv", "张三", " 周五前 把报告发你 ", now)
        assertEquals(a, b)
    }

    @Test
    fun `来源 会话 发送者任一变化都会改变 ID`() {
        val base = MessageIdFactory.forMessage("com.tencent.mm", "conv", "张三", "周五见", now)
        assertNotEquals(base, MessageIdFactory.forMessage("com.tencent.mobileqq", "conv", "张三", "周五见", now))
        assertNotEquals(base, MessageIdFactory.forMessage("com.tencent.mm", "conv2", "张三", "周五见", now))
        assertNotEquals(base, MessageIdFactory.forMessage("com.tencent.mm", "conv", "李四", "周五见", now))
    }

    @Test
    fun `ID 是 64 位十六进制字符串`() {
        val id = MessageIdFactory.forMessage("com.tencent.mm", "conv", null, "周五见", now)
        assertEquals(64, id.length)
        assertTrue(id.all { it in "0123456789abcdef" })
    }

    @Test
    fun `时间桶只依赖绝对毫秒 与默认时区无关`() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val utc = MessageIdFactory.forMessage("com.tencent.mm", "conv", "张三", "周五见", now)
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
            val shanghai = MessageIdFactory.forMessage("com.tencent.mm", "conv", "张三", "周五见", now)

            assertEquals("消息 ID 不应受设备时区影响", utc, shanghai)
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun `文本归一化折叠连续空白`() {
        assertEquals("a b c", MessageIdFactory.normalize("  a \t b\n c  "))
        assertFalse(MessageIdFactory.normalize("a").contains(" "))
    }
}
