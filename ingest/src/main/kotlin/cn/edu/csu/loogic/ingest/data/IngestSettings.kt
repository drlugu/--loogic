package cn.edu.csu.loogic.ingest.data

import android.content.Context
import androidx.core.content.edit
import java.util.concurrent.TimeUnit

/**
 * 采集设置。用 SharedPreferences 而不是 DataStore，理由是这里的读取发生在
 * NotificationListenerService 的回调里（可能很频繁），要的是同步、零协程开销；
 * 写入只由用户在设置页触发，不需要响应式流。
 */
class IngestSettings(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /** 采集总开关。关掉后任何通道都不写数据。 */
    fun isCaptureEnabled(): Boolean = prefs.getBoolean(KEY_CAPTURE_ENABLED, DEFAULT_CAPTURE_ENABLED)

    fun setCaptureEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_CAPTURE_ENABLED, enabled) }
    }

    /** 允许采集的应用包名。默认只开三个最常见的聊天来源。 */
    fun allowedPackages(): Set<String> =
        prefs.getStringSet(KEY_ALLOWED_PACKAGES, null)?.toSet() ?: DEFAULT_ALLOWED_PACKAGES

    fun setAllowedPackages(packages: Set<String>) {
        prefs.edit { putStringSet(KEY_ALLOWED_PACKAGES, packages.toSet()) }
    }

    fun setPackageAllowed(packageName: String, allowed: Boolean) {
        val current = allowedPackages().toMutableSet()
        if (allowed) current += packageName else current -= packageName
        setAllowedPackages(current)
    }

    /**
     * 无障碍补全通道开关。
     * 默认关闭：它需要用户在系统设置里额外授权，属于"要用户多走一步"的能力，
     * 必须由用户主动打开，不能默认替他决定。
     */
    fun isAccessibilityChannelEnabled(): Boolean = prefs.getBoolean(KEY_A11Y_ENABLED, false)

    fun setAccessibilityChannelEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_A11Y_ENABLED, enabled) }
    }

    /** 原文保留天数，到期由仓库自动清理。 */
    fun retentionDays(): Int = prefs.getInt(KEY_RETENTION_DAYS, DEFAULT_RETENTION_DAYS)

    fun setRetentionDays(days: Int) {
        prefs.edit { putInt(KEY_RETENTION_DAYS, days.coerceIn(MIN_RETENTION_DAYS, MAX_RETENTION_DAYS)) }
    }

    /** 早于这个时间点的数据应被清除。 */
    fun retentionCutoffMillis(nowMillis: Long): Long =
        nowMillis - TimeUnit.DAYS.toMillis(retentionDays().toLong())

    companion object {
        const val PREF_NAME = "loogic_ingest_settings"

        const val KEY_CAPTURE_ENABLED = "capture_enabled"
        const val KEY_ALLOWED_PACKAGES = "allowed_packages"
        const val KEY_A11Y_ENABLED = "accessibility_channel_enabled"
        const val KEY_RETENTION_DAYS = "retention_days"

        const val DEFAULT_CAPTURE_ENABLED = true
        const val DEFAULT_RETENTION_DAYS = 7
        const val MIN_RETENTION_DAYS = 1
        const val MAX_RETENTION_DAYS = 30

        /** 最常见的聊天来源，作为默认允许列表。 */
        val DEFAULT_ALLOWED_PACKAGES: Set<String> = setOf(
            "com.tencent.mm",
            "com.tencent.mobileqq",
            "com.android.mms",
        )
    }
}
