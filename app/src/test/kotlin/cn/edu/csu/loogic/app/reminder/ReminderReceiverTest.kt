package cn.edu.csu.loogic.app.reminder

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import cn.edu.csu.loogic.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 提醒触发后的本地通知：标题、内容、点击落地页与权限短路。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderReceiverTest {

    private lateinit var application: Application
    private lateinit var receiver: ReminderReceiver

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        receiver = ReminderReceiver()
    }

    private fun intent(
        commitmentId: String? = "c-1",
        title: String? = "交项目报告",
        startMillis: Long = 1_764_000_000_000L,
    ) = Intent(application, ReminderReceiver::class.java).apply {
        commitmentId?.let { putExtra(ReminderScheduler.EXTRA_COMMITMENT_ID, it) }
        title?.let { putExtra(ReminderScheduler.EXTRA_TITLE, it) }
        putExtra(ReminderScheduler.EXTRA_START, startMillis)
    }

    private fun notificationManager(): NotificationManager =
        application.getSystemService(NotificationManager::class.java)

    @Test
    fun `收到提醒显示通知并带标题`() {
        receiver.onReceive(application, intent())

        val manager = shadowOf(notificationManager())
        assertEquals(1, manager.size())
        val notification = manager.getNotification("c-1".hashCode() and 0x7FFF)
        assertNotNull(notification)
        assertEquals("交项目报告", notification.extras.getCharSequence("android.title")?.toString())
        assertEquals(1, manager.notificationChannels.count { it.id == ReminderScheduler.CHANNEL_ID })
    }

    @Test
    fun `点击通知会打开主界面并带上承诺 ID`() {
        receiver.onReceive(application, intent(commitmentId = "c-42"))

        val notification = shadowOf(notificationManager()).getNotification("c-42".hashCode() and 0x7FFF)
        assertNotNull(notification)
        val contentIntent = shadowOf(notification.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, contentIntent.component?.className)
        assertEquals("c-42", contentIntent.getStringExtra(ReminderScheduler.EXTRA_COMMITMENT_ID))
    }

    @Test
    fun `没有承诺 ID 时不发通知`() {
        receiver.onReceive(application, intent(commitmentId = null))

        assertEquals(0, shadowOf(notificationManager()).size())
    }

    @Test
    fun `没有通知权限时不发通知`() {
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        receiver.onReceive(application, intent())

        assertEquals(0, shadowOf(notificationManager()).size())
    }

    @Test
    fun `没有开始时间时用通用提示文案`() {
        receiver.onReceive(application, intent(startMillis = 0L))

        val notification = shadowOf(notificationManager()).getNotification("c-1".hashCode() and 0x7FFF)
        assertNotNull(notification)
        assertNotNull(notification.extras.getCharSequence("android.text"))
    }
}
