package cn.edu.csu.loogic.app.data

import android.content.Context
import androidx.core.content.edit

/** 应用级设置：目前只有"解析时区覆盖"、「提醒提前量」与「原文遮挡」。 */
class AppPreferences(context: Context) {

    private val prefs = context.getSharedPreferences("loogic_app", Context.MODE_PRIVATE)

    /** 用户显式设置的 IANA 时区；null 表示跟随设备。 */
    fun userTimeZone(): String? = prefs.getString(KEY_USER_ZONE, null)?.takeIf { it.isNotBlank() }

    fun setUserTimeZone(zoneId: String?) {
        prefs.edit {
            if (zoneId.isNullOrBlank()) remove(KEY_USER_ZONE) else putString(KEY_USER_ZONE, zoneId)
        }
    }

    /** 提前多少分钟提醒，默认 10。 */
    fun reminderMinutes(): Int = prefs.getInt(KEY_REMINDER_MINUTES, DEFAULT_REMINDER_MINUTES)

    fun setReminderMinutes(minutes: Int) {
        prefs.edit { putInt(KEY_REMINDER_MINUTES, minutes.coerceIn(0, 120)) }
    }

    /** 采集页是否遮挡最近消息原文（截图/投屏/演示场景），默认不遮挡。 */
    fun hideMessageText(): Boolean = prefs.getBoolean(KEY_HIDE_MESSAGE_TEXT, false)

    fun setHideMessageText(hide: Boolean) {
        prefs.edit { putBoolean(KEY_HIDE_MESSAGE_TEXT, hide) }
    }

    /**
     * 是否已经向系统申请过通知权限（Android 13+）。
     *
     * 用来区分"首次启动"和"之前已经问过"：前者直接请求，后者若系统不再弹框就引导去设置（T-92）。
     */
    fun notificationPermissionRequested(): Boolean = prefs.getBoolean(KEY_NOTIFICATION_REQUESTED, false)

    fun markNotificationPermissionRequested() {
        prefs.edit { putBoolean(KEY_NOTIFICATION_REQUESTED, true) }
    }

    private companion object {
        const val KEY_USER_ZONE = "user_time_zone"
        const val KEY_REMINDER_MINUTES = "reminder_minutes"
        const val KEY_HIDE_MESSAGE_TEXT = "hide_message_text"
        const val KEY_NOTIFICATION_REQUESTED = "notification_permission_requested"
        const val DEFAULT_REMINDER_MINUTES = 10
    }
}
