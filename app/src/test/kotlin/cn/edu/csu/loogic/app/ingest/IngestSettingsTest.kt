package cn.edu.csu.loogic.app.ingest

import android.app.Application
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.ingest.data.IngestSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * 采集设置（隐私/采集边界旋钮）：默认值、切换持久化、保留天数上下限。
 *
 * 读取发生在通知回调里，必须是同步、低成本的；这里验证「写入 → 重新读」的语义。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IngestSettingsTest {

    private lateinit var application: Application
    private lateinit var settings: IngestSettings

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        settings = IngestSettings(application)
    }

    @Test
    fun `默认值：采集开 无障碍关 保留七天 只允许三个聊天来源`() {
        assertTrue(settings.isCaptureEnabled())
        assertFalse(settings.isAccessibilityChannelEnabled())
        assertEquals(7, settings.retentionDays())
        assertEquals(IngestSettings.DEFAULT_ALLOWED_PACKAGES, settings.allowedPackages())
        assertEquals(
            setOf("com.tencent.mm", "com.tencent.mobileqq", "com.android.mms"),
            settings.allowedPackages(),
        )
    }

    @Test
    fun `采集与无障碍开关持久化`() {
        settings.setCaptureEnabled(false)
        settings.setAccessibilityChannelEnabled(true)

        // 新实例读同一 SharedPreferences，验证真的写入了磁盘层
        val reopened = IngestSettings(application)
        assertFalse(reopened.isCaptureEnabled())
        assertTrue(reopened.isAccessibilityChannelEnabled())
    }

    @Test
    fun `允许列表可增删并支持清空`() {
        settings.setPackageAllowed("com.tencent.mm", false)
        assertFalse(settings.allowedPackages().contains("com.tencent.mm"))

        settings.setPackageAllowed("com.tencent.mm", true)
        assertTrue(settings.allowedPackages().contains("com.tencent.mm"))

        settings.setPackageAllowed("com.example.newchat", true)
        assertTrue(settings.allowedPackages().contains("com.example.newchat"))

        settings.setAllowedPackages(emptySet())
        assertTrue("清空后应保持清空，不回退默认值", settings.allowedPackages().isEmpty())
    }

    @Test
    fun `保留天数限制在 1 到 30 天`() {
        settings.setRetentionDays(0)
        assertEquals(1, settings.retentionDays())

        settings.setRetentionDays(99)
        assertEquals(30, settings.retentionDays())

        settings.setRetentionDays(14)
        assertEquals(14, settings.retentionDays())
    }

    @Test
    fun `保留截止时间等于当前时间减去保留天数`() {
        val now = 1_764_000_000_000L
        settings.setRetentionDays(3)

        assertEquals(now - TimeUnit.DAYS.toMillis(3), settings.retentionCutoffMillis(now))
    }

    @Test
    fun `偏好文件与键名稳定（升级不丢设置）`() {
        // 键名是持久化契约：改名等于让老用户设置失效，此处固定
        assertEquals("loogic_ingest_settings", IngestSettings.PREF_NAME)
        assertEquals("capture_enabled", IngestSettings.KEY_CAPTURE_ENABLED)
        assertEquals("allowed_packages", IngestSettings.KEY_ALLOWED_PACKAGES)
        assertEquals("accessibility_channel_enabled", IngestSettings.KEY_A11Y_ENABLED)
        assertEquals("retention_days", IngestSettings.KEY_RETENTION_DAYS)
        assertEquals(IngestChannel.NOTIFICATION, IngestChannel.valueOf("NOTIFICATION"))
    }
}
