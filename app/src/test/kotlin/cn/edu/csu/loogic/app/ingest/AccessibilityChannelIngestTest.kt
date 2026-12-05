package cn.edu.csu.loogic.app.ingest

import android.app.Application
import android.app.Notification
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import androidx.core.app.NotificationCompat
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.core.ingest.RejectReason
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.ingest.IngestContainer
import cn.edu.csu.loogic.ingest.IngestRuntime
import cn.edu.csu.loogic.ingest.platform.AccessibilityEventTime
import cn.edu.csu.loogic.ingest.platform.CaptureAccessibilityService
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
 * 无障碍备用通道：事件时间换算 + 「通知状态变化事件 → 解析 → 采集」端到端。
 *
 * 重点回归：`AccessibilityEvent.eventTime` 是 uptime，直接当 epoch 会让管线按过期丢弃，
 * 备用通道曾因此整套失效。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccessibilityChannelIngestTest {

    private lateinit var application: Application
    private lateinit var service: CaptureAccessibilityService
    private lateinit var runtime: IngestContainer

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        service = Robolectric.buildService(CaptureAccessibilityService::class.java).create().get()
        runtime = IngestRuntime.get(service.applicationContext)
    }

    @After
    fun tearDown() {
        IngestRuntime.reset()
    }

    private fun notification(
        title: String = "三人小组",
        text: String = "下周一上午十点交材料",
    ): Notification = NotificationCompat.Builder(application, "test")
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(title)
        .setContentText(text)
        .build()

    @Suppress("DEPRECATION") // 测试需要直接构造系统事件；生产回调由系统产生
    private fun event(
        eventType: Int = AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED,
        packageName: String? = "com.tencent.mm",
        parcelable: Any? = notification(),
    ): AccessibilityEvent {
        val event = AccessibilityEvent.obtain(eventType) ?: error("无法创建 AccessibilityEvent")
        event.packageName = packageName
        @Suppress("DEPRECATION")
        event.parcelableData = parcelable as? android.os.Parcelable
        return event
    }

    private fun state() = runtime.repository.state.value

    private fun awaitUntil(label: String, timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        val state = state()
        throw AssertionError(
            "等待超时：$label；recent=${state.recent.map { it.text }}；reject=${state.rejectCounts}；error=${state.lastError}",
        )
    }

    @Test
    fun `uptime 事件时间换算为 epoch 时间`() {
        val nowEpoch = 1_764_000_000_000L
        val nowUptime = 500_000L

        // 10 秒前发生的事件
        assertEquals(nowEpoch - 10_000L, AccessibilityEventTime.toEpochMillis(nowUptime - 10_000L, nowUptime, nowEpoch))
        // 没填 eventTime：退化为当前时间
        assertEquals(nowEpoch, AccessibilityEventTime.toEpochMillis(0L, nowUptime, nowEpoch))
        // 未来时间不可信：退化为当前时间
        assertEquals(nowEpoch, AccessibilityEventTime.toEpochMillis(nowUptime + 5_000L, nowUptime, nowEpoch))
    }

    @Test
    fun `开启备用通道后通知事件被采集且时间接近当前`() {
        runtime.settings.setAccessibilityChannelEnabled(true)
        val before = System.currentTimeMillis()

        service.onAccessibilityEvent(event())

        awaitUntil("无障碍事件入库") { state().recent.isNotEmpty() }
        val saved = state().recent.single()
        assertEquals(IngestChannel.ACCESSIBILITY, saved.channel)
        assertEquals("下周一上午十点交材料", saved.text)
        assertEquals("三人小组", saved.conversationTitle)
        assertTrue(
            "事件时间必须换算成当前 epoch（实际 ${saved.receivedAtMillis}，当前 $before）",
            saved.receivedAtMillis >= before - 5_000L && saved.receivedAtMillis <= System.currentTimeMillis() + 1_000L,
        )
    }

    @Test
    fun `备用通道默认关闭时不采集`() {
        service.onAccessibilityEvent(event())

        // 关闭状态下不应产生任何入库（给异步管线留出时间后仍为空）
        Thread.sleep(150)
        assertTrue(state().recent.isEmpty())
        assertTrue(state().rejectCounts.isEmpty())
    }

    @Test
    fun `非通知状态变化事件被忽略`() {
        runtime.settings.setAccessibilityChannelEnabled(true)
        service.onAccessibilityEvent(event(eventType = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED))

        Thread.sleep(150)
        assertTrue(state().recent.isEmpty())
    }

    @Test
    fun `缺少通知数据的事件被忽略`() {
        runtime.settings.setAccessibilityChannelEnabled(true)
        service.onAccessibilityEvent(event(parcelable = null))

        Thread.sleep(150)
        assertTrue(state().recent.isEmpty())
    }

    @Test
    fun `非允许应用的通知事件被丢弃并计入原因`() {
        runtime.settings.setAccessibilityChannelEnabled(true)
        service.onAccessibilityEvent(event(packageName = "com.android.systemui"))

        awaitUntil("非允许应用被丢弃") { state().rejectCounts[RejectReason.PACKAGE_NOT_ALLOWED] == 1 }
        assertTrue(state().recent.isEmpty())
    }

    @Test
    fun `空事件不崩溃`() {
        service.onAccessibilityEvent(null)
        service.onInterrupt()

        assertTrue(state().recent.isEmpty())
    }
}
