package cn.edu.csu.loogic.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.edu.csu.loogic.app.data.AppPreferences
import cn.edu.csu.loogic.app.data.CommitmentStore

/**
 * 开机 / 应用更新后恢复提醒。
 *
 * AlarmManager 的闹钟在重启后会被系统清空，如果不恢复，用户会"静默地丢掉"提醒；
 * 这里从本地库读回已写入日历的承诺，重新排一遍。
 *
 * 线程模型：[onReceive] 运行在主线程，读库与批量排闹钟都放到后台线程，
 * 并用 `goAsync()` 让系统等待恢复完成，避免开机时主线程被数据库阻塞。
 */
class ReminderRestoreReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val pendingResult = goAsync()
        Thread(
            {
                try {
                    restore(context.applicationContext)
                } finally {
                    pendingResult.finish()
                }
            },
            "loogic-reminder-restore",
        ).start()
    }

    private fun restore(context: Context) {
        runCatching {
            ReminderScheduler.ensureChannel(context)
            val store = CommitmentStore(context)
            try {
                val scheduler = ReminderScheduler(context)
                val reminderMinutes = AppPreferences(context).reminderMinutes()
                val now = System.currentTimeMillis()

                ReminderRestorePlanner.dueReminders(store.all(), now, reminderMinutes)
                    .forEach { spec -> scheduler.schedule(spec) }
            } finally {
                store.close()
            }
        }
    }
}
