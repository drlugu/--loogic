package cn.edu.csu.loogic.app.ingest

import android.app.Application
import android.app.Notification
import android.os.Process
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.core.ingest.RejectReason
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.ingest.IngestRuntime
import cn.edu.csu.loogic.ingest.platform.CaptureNotificationListenerService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * M1 主通道端到端：系统通知监听回调 → 通知解析 → 采集规则 → 落库。
 *
 * 直接实例化 `NotificationListenerService` 并调用回调（Robolectric 不需要真实系统通知），
 * 验证「通知 → 原始消息」链路与丢弃原因。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationListenerIngestTest {

    private lateinit var application: Application
    private lateinit var service: CaptureNotificationListenerService
    private lateinit var runtime: cn.edu.csu.loogic.ingest.IngestContainer

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        // 不要在 @Before reset：Application.onCreate 可能已创建容器并触发了数据库 purge，
        // 立刻 reset + 新建容器会让两个 SQLite 连接并发打开同一文件（SQLITE_BUSY）。
        service = Robolectric.buildService(CaptureNotificationListenerService::class.java).create().get()
        runtime = IngestRuntime.get(service.applicationContext)
    }

    @After
    fun tearDown() {
        IngestRuntime.reset()
    }

    private fun notification(
        title: String = "三人小组",
        text: String = "明天下午三点开会，记得带材料",
        groupSummary: Boolean = false,
    ): Notification = NotificationCompat.Builder(application, "test")
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(title)
        .setContentText(text)
        .setGroupSummary(groupSummary)
        .build()

    @Suppress("DEPRECATION") // 测试需要直接构造 StatusBarNotification；系统回调本身由框架产生
    private fun sbn(
        packageName: String = "com.tencent.mm",
        tag: String? = "conv-tag-1",
        notification: Notification = notification(),
    ): StatusBarNotification {
        val uid = Process.myUid()
        return StatusBarNotification(
            packageName,
            packageName,
            1,
            tag,
            uid,
            1,
            0,
            notification,
            UserHandle.getUserHandleForUid(uid),
            System.currentTimeMillis(),
        )
    }

    private fun awaitUntil(label: String, timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        val state = runtime.repository.state.value
        throw AssertionError(
            "等待超时：$label；recent=${state.recent.map { it.text }}；" +
                "reject=${state.rejectCounts}；error=${state.lastError}；" +
                "total=${state.totalCount}；capture=${runtime.settings.isCaptureEnabled()}；" +
                "allowed=${runtime.settings.allowedPackages()}",
        )
    }

    private fun state() = runtime.repository.state.value

    @Test
    fun `聊天通知被采集并落库`() {
        service.onNotificationPosted(sbn())

        awaitUntil("通知内容入库") { state().recent.any { it.text == "明天下午三点开会，记得带材料" } }
        val saved = state().recent.first { it.text == "明天下午三点开会，记得带材料" }
        assertEquals(IngestChannel.NOTIFICATION, saved.channel)
        assertEquals("三人小组", saved.conversationTitle)
        assertEquals("com.tencent.mm", saved.sourcePackage)
        assertEquals("conv-tag-1", saved.conversationKey)
    }

    @Test
    fun `群聊汇总通知被丢弃并计入原因`() {
        service.onNotificationPosted(sbn(notification = notification(groupSummary = true)))

        awaitUntil("汇总通知被丢弃") { state().rejectCounts[RejectReason.GROUP_SUMMARY] == 1 }
        assertTrue(state().recent.isEmpty())
    }

    @Test
    fun `非允许应用的通知被丢弃并计入原因`() {
        service.onNotificationPosted(sbn(packageName = "com.android.systemui"))

        awaitUntil("非允许应用被丢弃") { state().rejectCounts[RejectReason.PACKAGE_NOT_ALLOWED] == 1 }
        assertTrue(state().recent.isEmpty())
    }

    @Test
    fun `空通知不崩溃也不入库`() {
        service.onNotificationPosted(null)

        assertTrue(state().recent.isEmpty())
    }

    @Test
    fun `连接与断开回调不抛出`() {
        service.onListenerConnected()
        service.onListenerDisconnected()

        // 走到这里即未向系统线程抛异常（断开时 rebind 失败也必须被吞掉）
        assertTrue(true)
    }
}
