package cn.edu.csu.loogic.core.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0：解析器骨架的输入校验与安全回退。
 *
 * 全部使用固定时间戳与显式时区，不依赖测试执行时的系统日期。
 */
class TimeNormalizerTest {

    private val normalizer: TimeNormalizer = SafeFallbackTimeNormalizer()

    private val base: Long = 1_764_000_000_000L
    private val zone: String = "Asia/Shanghai"

    // ---- 安全回退 ----

    @Test
    fun `无法识别的文本安全回退为模糊`() {
        val result = normalizer.parse("周五前把报告发你", base, zone)

        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertFalse(result.expr.hasResolvedWindow)
        assertTrue(result.needsConfirmation)
        assertEquals(ParseReason.UNSUPPORTED_FORMAT, result.reason)
    }

    @Test
    fun `中英文文本在 P0 都回退为模糊`() {
        val chinese = normalizer.parse("明天下午三点开会", base, zone)
        val english = normalizer.parse("tomorrow 3pm", base, zone)

        assertEquals(TimePrecision.VAGUE, chinese.expr.precision)
        assertEquals(TimePrecision.VAGUE, english.expr.precision)
    }

    @Test
    fun `回退结果没有时间窗口也不伪造日期`() {
        val result = normalizer.parse("下周三", base, zone)

        assertNull(result.expr.startMillis)
        assertNull(result.expr.endMillis)
        assertNull(result.expr.durationMillis)
        assertEquals(base, result.expr.baseMillis)
    }

    @Test
    fun `回退结果置信度为 0 且必须确认`() {
        val result = normalizer.parse("尽快", base, zone)

        assertEquals(0f, result.confidence, 0.0001f)
        assertTrue(result.needsConfirmation)
        assertEquals(ParseReason.UNSUPPORTED_FORMAT, result.reason)
    }

    // ---- 原文与基准保留 ----

    @Test
    fun `原始文本原样保留`() {
        val text = "  周五前把报告发你  "
        val result = normalizer.parse(text, base, zone)

        assertEquals(text, result.expr.raw)
    }

    @Test
    fun `显式保留接收时间戳`() {
        val result = normalizer.parse("周五前", base, zone)

        assertEquals(base, result.expr.baseMillis)
        assertEquals(TimeBaseSource.MESSAGE_RECEIVED, result.expr.baseSource)
    }

    @Test
    fun `不同接收时间戳得到对应基准`() {
        val other = base + 86_400_000L

        assertEquals(base, normalizer.parse("明天", base, zone).expr.baseMillis)
        assertEquals(other, normalizer.parse("明天", other, zone).expr.baseMillis)
    }

    @Test
    fun `显式记录解析时区`() {
        val result = normalizer.parse("明天", base, "Europe/Berlin")

        assertEquals("Europe/Berlin", result.expr.parseZoneId)
    }

    @Test
    fun `不读取系统时区 两个时区各自独立`() {
        val shanghai = normalizer.parse("明天", base, "Asia/Shanghai")
        val utc = normalizer.parse("明天", base, "UTC")

        assertEquals("Asia/Shanghai", shanghai.expr.parseZoneId)
        assertEquals("UTC", utc.expr.parseZoneId)
        // 系统默认时区与本结果无关：即便系统时区恰好是 Asia/Shanghai，UTC 那次也必须是 UTC
        assertFalse(utc.expr.parseZoneId == "Asia/Shanghai")
    }

    // ---- 输入校验 ----

    @Test
    fun `空文本被拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            normalizer.parse("", base, zone)
        }
    }

    @Test
    fun `纯空白文本被拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            normalizer.parse("   \t\n ", base, zone)
        }
    }

    @Test
    fun `无效时间戳被拒绝`() {
        assertThrows(IllegalArgumentException::class.java) {
            normalizer.parse("明天", 0L, zone)
        }
        assertThrows(IllegalArgumentException::class.java) {
            normalizer.parse("明天", -1L, zone)
        }
    }

    @Test
    fun `非法时区被拒绝`() {
        listOf("", "  ", "Mars/Olympus", "+08:00", "GMT+8").forEach { badZone ->
            assertThrows("应拒绝时区：$badZone", IllegalArgumentException::class.java) {
                normalizer.parse("明天", base, badZone)
            }
        }
    }

    // ---- 与冻结契约一致性 ----

    @Test
    fun `回退结果满足冻结契约`() {
        val result = normalizer.parse("周五前", base, zone)

        // TimeExpr 构造器已经校验过，这里显式断言业务含义
        assertEquals(TimePrecision.VAGUE, result.expr.precision)
        assertTrue(result.expr.needsUserInput)
        assertFalse(result.expr.occupiesTime)
        assertNull(result.expr.deadlineMillis)
        assertEquals(zone, result.expr.parseZoneId)
        assertEquals(base, result.expr.baseMillis)
        assertEquals("周五前", result.expr.raw)
    }
}
