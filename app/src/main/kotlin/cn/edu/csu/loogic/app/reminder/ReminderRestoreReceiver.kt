package cn.edu.csu.loogic.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.edu.csu.loogic.app.data.CommitmentStore
import cn.edu.csu.loogic.core.calendar.CalendarEventFactory
import cn.edu.csu.loogic.core.commitment.CommitmentStatus

/**
 * 开机 / 应用更新后恢复提醒。
 *
 * AlarmManager 的闹钟在重启后会被系统清空，如果不恢复，用户会"静默地丢掉"提醒；
 * 这里从本地库读回已写入日历的承诺，重新排一遍。
 */
class ReminderRestoreReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        runCatching {
            ReminderScheduler.ensureChannel(context)
            val store = CommitmentStore(context)
            val scheduler = ReminderScheduler(context)
            store.all()
                .filter { it.status == CommitmentStatus.SCHEDULED }
                .forEach { commitment ->
                    CalendarEventFactory.from(commitment)?.let { spec ->
                        if (spec.reminderAtMillis > System.currentTimeMillis()) scheduler.schedule(spec)
                    }
                }
        }
    }
}
