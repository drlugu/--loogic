package cn.edu.csu.loogic.app.ingest

import android.app.Application
import android.app.Notification
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import androidx.core.app.NotificationCompat
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.ingest.IngestContainer
import cn.edu.csu.loogic.ingest.IngestRuntime
import cn.edu.csu.loogic.ingest.platform.CaptureAccessibilityService
import cn.edu.csu.loogic.ingest.platform.CaptureNotificationListenerService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 双通道去重端到端：同一条微信消息同时从「通知监听」与「无障碍」到达时只能入库一条。
 *
 * 两条通道的会话标识要对齐：通知不带 tag 时取 `notification.group`，无障碍同样走 group 回退，
 * 于是消息 ID（来源 + 会话 + 发送者 + 文本 + 分钟桶）一致，数据库幂等写入生效。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DualChannelDedupeTest {

    private lateinit var application: Application
    private lateinit var notificationService: CaptureNotificationListenerService
    private lateinit var accessibilityService: CaptureAccessibilityService
    private lateinit var runtime: IngestContainer

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        notificationService = Robolectric.buildService(CaptureNotificationListenerService::class.java).create().get()
        accessibilityService = Robolectric.buildService(CaptureAccessibilityService::class.java).create().get()
        runtime = IngestRuntime.get(application)
        runtime.settings.setAccessibilityChannelEnabled(true)
    }

    @After
    fun tearDown() {
        IngestRuntime.reset()
    }

    private fun notification(): Notification = NotificationCompat.Builder(application, "test")
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle("三人小组")
        .setContentText("明天下午三点开会，记得带材料")
        .setGroup("group-1")
        .build()

    @Suppress("DEPRECATION")
    private fun sbn(postTimeMillis: Long = System.currentTimeMillis()): StatusBarNotification {
        val uid = Process.myUid()
        return StatusBarNotification(
            "com.tencent.mm",
            "com.tencent.mm",
            1,
            null, // 不带 tag：通知与无障碍都回退到 notification.group
            uid,
            1,
            0,
            notification(),
            UserHandle.getUserHandleForUid(uid),
            postTimeMillis,
        )
    }

    @Suppress("DEPRECATION")
    private fun accessibilityEvent(): AccessibilityEvent {
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED)
        event.packageName = "com.tencent.mm"
        event.parcelableData = notification()
        return event
    }

    /** 避开分钟边界，防止「同一条消息」被分到两个时间桶。 */
    private fun waitForSafeMinuteBoundary() {
        val remainder = System.currentTimeMillis() % 60_000L
        if (remainder > 55_000L) {
            Thread.sleep(60_000L - remainder + 200L)
        }
    }

    private fun awaitUntil(label: String, timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        val state = runtime.repository.state.value
        throw AssertionError("等待超时：$label；recent=${state.recent.map { it.text }}；total=${state.totalCount}")
    }

    private fun state() = runtime.repository.state.value

    @Test
    fun `通知先到 无障碍重复到达只入库一条`() {
        waitForSafeMinuteBoundary()

        notificationService.onNotificationPosted(sbn())
        awaitUntil("通知通道入库") { state().totalCount == 1 }
        accessibilityService.onAccessibilityEvent(accessibilityEvent())

        Thread.sleep(200)
        assertEquals("同一条消息不应重复入库", 1, state().totalCount)
        assertEquals(IngestChannel.NOTIFICATION, state().recent.single().channel)
    }

    @Test
    fun `无障碍先到 通知重复到达只入库一条`() {
        waitForSafeMinuteBoundary()

        accessibilityService.onAccessibilityEvent(accessibilityEvent())
        awaitUntil("无障碍通道入库") { state().totalCount == 1 }
        notificationService.onNotificationPosted(sbn())

        Thread.sleep(200)
        assertEquals("同一条消息不应重复入库", 1, state().totalCount)
        assertEquals(IngestChannel.ACCESSIBILITY, state().recent.single().channel)
    }

    @Test
    fun `同一通知重复投递只入库一条`() {
        waitForSafeMinuteBoundary()
        val saved = sbn()

        notificationService.onNotificationPosted(saved)
        awaitUntil("第一次入库") { state().totalCount == 1 }
        notificationService.onNotificationPosted(saved)

        Thread.sleep(200)
        assertEquals(1, state().totalCount)
    }

    @Test
    fun `跨分钟的同内容消息是两条`() {
        // 用「过去」的两个不同分钟（未来时间会被管线收敛到 now，无法跨桶）
        val base = System.currentTimeMillis()

        notificationService.onNotificationPosted(sbn(postTimeMillis = base - 120_000L))
        awaitUntil("第一条入库") { state().totalCount == 1 }
        notificationService.onNotificationPosted(sbn(postTimeMillis = base - 60_000L))

        awaitUntil("第二条入库") { state().totalCount == 2 }
    }
}
