package cn.edu.csu.loogic.app.reminder

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import cn.edu.csu.loogic.app.MainActivity
import cn.edu.csu.loogic.app.R
import java.time.Instant
import java.util.TimeZone
import org.junit.After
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
 * 提醒触发后的本地通知：标题、内容、时区展示、点击落地页与权限短路。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderReceiverTest {

    private lateinit var application: Application
    private lateinit var receiver: ReminderReceiver
    private val originalDefaultZone: TimeZone = TimeZone.getDefault()

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        receiver = ReminderReceiver()
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalDefaultZone)
    }

    private fun intent(
        commitmentId: String? = "c-1",
        title: String? = "交项目报告",
        startMillis: Long = 1_764_000_000_000L,
        endMillis: Long? = null,
    ) = Intent(application, ReminderReceiver::class.java).apply {
        commitmentId?.let { putExtra(ReminderScheduler.EXTRA_COMMITMENT_ID, it) }
        title?.let { putExtra(ReminderScheduler.EXTRA_TITLE, it) }
        putExtra(ReminderScheduler.EXTRA_START, startMillis)
        endMillis?.let { putExtra(ReminderScheduler.EXTRA_END, it) }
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
    fun `提醒开始时间按承诺解析时区展示`() {
        // 设备时区 +8，但承诺解析时区是 UTC：通知里的开始时间应与 App 内一致（15:00，而不是 23:00）
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        val start = Instant.parse("2026-08-01T15:00:00Z").toEpochMilli()

        receiver.onReceive(
            application,
            intent(startMillis = start).putExtra(ReminderScheduler.EXTRA_TIME_ZONE, "UTC"),
        )

        val notification = shadowOf(notificationManager()).getNotification("c-1".hashCode() and 0x7FFF)
        assertNotNull(notification)
        assertEquals(
            application.getString(R.string.reminder_start_time, "08-01 15:00"),
            notification!!.extras.getCharSequence("android.text")?.toString(),
        )
    }

    @Test
    fun `时区缺失或非法时回退设备时区展示开始时间`() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        val start = Instant.parse("2026-08-01T15:00:00Z").toEpochMilli()

        receiver.onReceive(
            application,
            intent(startMillis = start).putExtra(ReminderScheduler.EXTRA_TIME_ZONE, "Mars/Olympus"),
        )

        val notification = shadowOf(notificationManager()).getNotification("c-1".hashCode() and 0x7FFF)
        assertNotNull(notification)
        assertEquals(
            application.getString(R.string.reminder_start_time, "08-01 23:00"),
            notification!!.extras.getCharSequence("android.text")?.toString(),
        )
    }

    @Test
    fun `全天区间提醒显示全天日期而不是零点时刻`() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        val start = Instant.parse("2026-07-31T16:00:00Z").toEpochMilli() // 08-01 00:00 +08
        val end = Instant.parse("2026-08-01T16:00:00Z").toEpochMilli()   // 08-02 00:00 +08

        receiver.onReceive(
            application,
            intent(startMillis = start, endMillis = end)
                .putExtra(ReminderScheduler.EXTRA_TIME_ZONE, "Asia/Shanghai"),
        )

        val notification = shadowOf(notificationManager()).getNotification("c-1".hashCode() and 0x7FFF)
        assertNotNull(notification)
        assertEquals(
            application.getString(R.string.reminder_all_day, "08-01"),
            notification!!.extras.getCharSequence("android.text")?.toString(),
        )
    }

    @Test
    fun `没有开始时间时用通用提示文案`() {
        receiver.onReceive(application, intent(startMillis = 0L))

        val notification = shadowOf(notificationManager()).getNotification("c-1".hashCode() and 0x7FFF)
        assertNotNull(notification)
        assertNotNull(notification.extras.getCharSequence("android.text"))
    }
}
