package cn.edu.csu.loogic.app.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import cn.edu.csu.loogic.app.MainActivity
import cn.edu.csu.loogic.app.R
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import cn.edu.csu.loogic.core.calendar.DayWindowMath

/**
 * App 内提醒：不依赖系统日历，承诺确认后即可设置。
 *
 * 用 AlarmManager + 通知，不需要网络与后台服务；精确闹钟不可用时退化为允许窗口，
 * 宁可晚几分钟，也不静默不提醒。
 */
class ReminderScheduler(private val context: Context) {

    fun schedule(spec: CalendarEventSpec): Boolean {
        val triggerAt = spec.reminderAtMillis
        if (triggerAt <= System.currentTimeMillis()) return false

        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        val pending = pendingIntent(spec)
        return runCatching {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                alarmManager.canScheduleExactAlarms()
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                alarmManager.setWindow(AlarmManager.RTC_WAKEUP, triggerAt, WINDOW_MILLIS, pending)
            }
            true
        }.getOrDefault(false)
    }

    fun cancel(commitmentId: String) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(EXTRA_COMMITMENT_ID, commitmentId)
        }
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode(commitmentId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { alarmManager.cancel(pending) }
    }

    private fun pendingIntent(spec: CalendarEventSpec): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(EXTRA_COMMITMENT_ID, spec.commitmentId)
            putExtra(EXTRA_TITLE, spec.title)
            putExtra(EXTRA_START, spec.startMillis)
            putExtra(EXTRA_END, spec.endMillis)
            // 通知里的开始时间要按承诺的解析时区展示（与 App 内一致），不能只依赖设备时区
            putExtra(EXTRA_TIME_ZONE, spec.timeZone)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode(spec.commitmentId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun requestCode(commitmentId: String): Int = commitmentId.hashCode() and 0x7FFF

    companion object {
        const val CHANNEL_ID = "loogic_reminders"
        private const val WINDOW_MILLIS = 10 * 60 * 1000L
        const val EXTRA_COMMITMENT_ID = "extra_commitment_id"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_START = "extra_start"

        /** 结束时刻；用于判定「全天」区间并按自然日展示（T-86）。 */
        const val EXTRA_END = "extra_end"

        /** 解析时区（IANA）；通知展示开始时间时使用，与 App 内卡片保持一致。 */
        const val EXTRA_TIME_ZONE = "extra_time_zone"

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.reminder_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.reminder_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }
    }
}

/** 提醒触发：发本地通知，并把用户带回待确认列表。 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val commitmentId = intent.getStringExtra(ReminderScheduler.EXTRA_COMMITMENT_ID) ?: return
        val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE)
            ?: context.getString(R.string.reminder_default_title)
        val start = intent.getLongExtra(ReminderScheduler.EXTRA_START, 0L)
        val end = intent.getLongExtra(ReminderScheduler.EXTRA_END, 0L)
        val zoneId = intent.getStringExtra(ReminderScheduler.EXTRA_TIME_ZONE)

        ReminderScheduler.ensureChannel(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val contentIntent = PendingIntent.getActivity(
            context,
            commitmentId.hashCode() and 0x7FFF,
            Intent(context, MainActivity::class.java).apply {
                putExtra(ReminderScheduler.EXTRA_COMMITMENT_ID, commitmentId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val text = when {
            start <= 0L -> context.getString(R.string.reminder_open_detail)
            // 自然日区间（全天/日期型）显示「全天：MM-dd」，不显示 00:00 的伪时刻（T-86）
            end > start && DayWindowMath.isAllDay(start, end, zoneId ?: "") -> context.getString(
                R.string.reminder_all_day,
                formatDate(zoneId, start),
            )
            else -> context.getString(R.string.reminder_start_time, formatStart(zoneId, start))
        }

        val notification = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(commitmentId.hashCode() and 0x7FFF, notification)
        }
    }

    /**
     * 按承诺的解析时区展示通知里的开始时间（与 App 内卡片同一时区）。
     *
     * 此前用 `DateFormat.format` 走设备时区：采集页覆盖解析时区后，通知里的时间与 App 内不一致（T-85）。
     * 时区缺失/非法时回退设备时区，保证通知仍能正常展示。
     */
    private fun formatStart(zoneId: String?, startMillis: Long): String {
        val zone = zoneOrSystem(zoneId)
        return java.time.LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(startMillis),
            zone,
        ).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    }

    /** 全天区间只显示日期（MM-dd）。 */
    private fun formatDate(zoneId: String?, startMillis: Long): String {
        val zone = zoneOrSystem(zoneId)
        return java.time.LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(startMillis),
            zone,
        ).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd"))
    }

    private fun zoneOrSystem(zoneId: String?): java.time.ZoneId =
        zoneId?.let { runCatching { java.time.ZoneId.of(it) }.getOrNull() }
            ?: java.time.ZoneId.systemDefault()
}
