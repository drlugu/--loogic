package cn.edu.csu.loogic.ingest.platform

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.view.accessibility.AccessibilityEvent
import android.util.Log
import cn.edu.csu.loogic.core.model.IngestChannel
import cn.edu.csu.loogic.ingest.IngestRuntime

/**
 * 补全通道：无障碍服务。
 *
 * 它只监听 `typeNotificationStateChanged`（见 res/xml/accessibility_service_config.xml），
 * 并且 canRetrieveWindowContent=false —— 也就是**读不到任何界面控件树**，
 * 只能在应用把通知投递给系统时看到同一份通知内容。
 *
 * 为什么还要它：部分 ROM 上 NotificationListenerService 拿到的 extras 会被裁剪，
 * 而无障碍通道能拿到更完整的 text 数组。两条通道同内容时由 ID 去重，不会重复入库。
 *
 * 默认关闭，必须在应用内显式打开（IngestSettings.isAccessibilityChannelEnabled）。
 */
class CaptureAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val safeEvent = event ?: return
        if (safeEvent.eventType != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return

        try {
            val container = IngestRuntime.get(applicationContext)
            if (!container.settings.isAccessibilityChannelEnabled()) return

            val packageName = safeEvent.packageName?.toString() ?: return
            val notification = safeEvent.parcelableData as? Notification ?: return

            val payload = NotificationPayloadFactory.from(
                packageName = packageName,
                notification = notification,
                // eventTime 是 uptime，必须换算成 epoch，否则会被采集管线当成过期消息丢弃
                postedAtMillis = AccessibilityEventTime.toEpochMillis(
                    eventUptimeMillis = safeEvent.eventTime,
                    nowUptimeMillis = android.os.SystemClock.uptimeMillis(),
                    nowEpochMillis = System.currentTimeMillis(),
                ),
                tag = null,
                key = null,
                channel = IngestChannel.ACCESSIBILITY,
            ) ?: return

            container.repository.ingest(payload)
        } catch (throwable: Throwable) {
            Log.w(TAG, "无障碍通道处理失败", throwable)
        }
    }

    override fun onInterrupt() {
        // 没有长期执行的动作需要中断。
    }

    companion object {
        private const val TAG = "LoogicA11y"
    }
}
