package cn.edu.csu.loogic.ingest.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/**
 * 三处授权状态的统一读取与跳转。
 *
 * 注意：**能不能采集，我们不猜，只查系统状态**。
 * 自检页据此显示绿/红，用户一眼就能判断"到底是没授权还是没消息"。
 */
object PermissionState {

    fun isNotificationListenerEnabled(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName)

    fun isAccessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, CaptureAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false

        val masterSwitch = runCatching {
            Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED)
        }.getOrDefault(0)
        if (masterSwitch != 1) return false

        val full = expected.flattenToString()
        val short = expected.flattenToShortString()
        return enabledServices.split(':').any { entry ->
            entry.equals(full, ignoreCase = true) || entry.equals(short, ignoreCase = true)
        }
    }

    /** 跳转「通知使用权」设置页。 */
    fun notificationListenerSettings(context: Context): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** 跳转「无障碍」设置页。 */
    fun accessibilitySettings(context: Context): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** 跳转本应用的通知设置（用于引导用户打开"消息详情"）。 */
    fun appNotificationSettings(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
