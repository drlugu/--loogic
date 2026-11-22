package cn.edu.csu.loogic.ingest.platform

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import cn.edu.csu.loogic.ingest.IngestRuntime

/**
 * 主通道：通知监听。
 *
 * 设计约束（都是踩过的坑）：
 * 1. 回调在系统线程上，绝不能做 I/O 或解析之外的耗时工作 —— 交给仓库的单线程执行器。
 * 2. 不能抛异常：系统会因此解绑服务，用户得重新去设置里授权。
 * 3. **不打印消息正文**。日志里只有包名与决策结果，避免原文泄漏到 logcat。
 * 4. 被系统断开后尝试 rebind，失败就安静地等用户重新授权。
 */
class CaptureNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            val payload = NotificationPayloadFactory.fromStatusBarNotification(sbn) ?: return
            IngestRuntime.get(applicationContext).repository.ingest(payload)
        } catch (throwable: Throwable) {
            // 不能把异常抛回系统线程，否则服务会被解绑。
            Log.w(TAG, "处理通知失败：${sbn.packageName}", throwable)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "通知监听已连接")
        try {
            IngestRuntime.get(applicationContext).repository.refresh()
        } catch (throwable: Throwable) {
            Log.w(TAG, "刷新采集状态失败", throwable)
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "通知监听被系统断开，尝试重新绑定")
        try {
            requestRebind(ComponentName(this, CaptureNotificationListenerService::class.java))
        } catch (throwable: Throwable) {
            Log.w(TAG, "重新绑定通知监听失败", throwable)
        }
    }

    companion object {
        private const val TAG = "LoogicNotifyListener"
    }
}
