package cn.edu.csu.loogic.core.commitment.assembly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 时区优先级与三种失败原因（T19–T21）。 */
class ZoneResolverTest {

    @Test
    fun `有效用户覆盖优先于设备时区`() {
        val resolver = ZoneResolver { "UTC" }

        val result = resolver.resolve("Asia/Shanghai")

        assertEquals(ZoneResolution.Available("Asia/Shanghai"), result)
    }

    @Test
    fun `没有用户覆盖时使用设备时区`() {
        val resolver = ZoneResolver { "America/New_York" }

        assertEquals(ZoneResolution.Available("America/New_York"), resolver.resolve(null))
    }

    @Test
    fun `T19 用户覆盖无效 不回退设备时区`() {
        val resolver = ZoneResolver { "Asia/Shanghai" }

        val result = resolver.resolve("Mars/Olympus")

        assertEquals(ZoneResolution.Unavailable(ZoneFailureReason.USER_OVERRIDE_INVALID), result)
    }

    @Test
    fun `T20 无覆盖且设备时区不可用`() {
        val resolver = ZoneResolver { null }

        assertEquals(ZoneResolution.Unavailable(ZoneFailureReason.DEVICE_ZONE_UNAVAILABLE), resolver.resolve(null))
    }

    @Test
    fun `T21 设备时区无效`() {
        val resolver = ZoneResolver { "Not/AZone" }

        assertEquals(ZoneResolution.Unavailable(ZoneFailureReason.DEVICE_ZONE_INVALID), resolver.resolve(null))
    }

    @Test
    fun `偏移量时区不被接受`() {
        val resolver = ZoneResolver { "UTC" }

        assertTrue(resolver.resolve("+08:00") is ZoneResolution.Unavailable)
    }
}
