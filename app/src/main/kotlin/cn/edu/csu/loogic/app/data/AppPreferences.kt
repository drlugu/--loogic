package cn.edu.csu.loogic.app.data

import android.content.Context

/** 应用级设置：目前只有"解析时区覆盖"。 */
class AppPreferences(context: Context) {

    private val prefs = context.getSharedPreferences("loogic_app", Context.MODE_PRIVATE)

    /** 用户显式设置的 IANA 时区；null 表示跟随设备。 */
    fun userTimeZone(): String? = prefs.getString(KEY_USER_ZONE, null)?.takeIf { it.isNotBlank() }

    fun setUserTimeZone(zoneId: String?) {
        prefs.edit().apply {
            if (zoneId.isNullOrBlank()) remove(KEY_USER_ZONE) else putString(KEY_USER_ZONE, zoneId)
        }.apply()
    }

    /** 提前多少分钟提醒，默认 10。 */
    fun reminderMinutes(): Int = prefs.getInt(KEY_REMINDER_MINUTES, DEFAULT_REMINDER_MINUTES)

    fun setReminderMinutes(minutes: Int) {
        prefs.edit().putInt(KEY_REMINDER_MINUTES, minutes.coerceIn(0, 120)).apply()
    }

    private companion object {
        const val KEY_USER_ZONE = "user_time_zone"
        const val KEY_REMINDER_MINUTES = "reminder_minutes"
        const val DEFAULT_REMINDER_MINUTES = 10
    }
}
