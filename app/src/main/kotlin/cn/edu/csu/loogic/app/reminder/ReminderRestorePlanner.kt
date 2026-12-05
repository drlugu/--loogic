package cn.edu.csu.loogic.app.reminder

import cn.edu.csu.loogic.core.calendar.CalendarEventFactory
import cn.edu.csu.loogic.core.calendar.CalendarEventSpec
import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentStatus

/**
 * 开机/更新后需要恢复的提醒筛选逻辑（纯函数，可在 JVM 单测）。
 *
 * 规则：
 * - 只恢复**已写入日历**（SCHEDULED）的承诺；
 * - 只恢复尚未到提醒时间的（已过期的不再补提醒）；
 * - 非占用型（截止/点事件）没有日历事件，自然不参与；
 * - 提前分钟数由用户设置决定。
 */
object ReminderRestorePlanner {

    fun dueReminders(
        commitments: List<Commitment>,
        nowMillis: Long,
        reminderMinutes: Int,
    ): List<CalendarEventSpec> =
        commitments
            .asSequence()
            .filter { it.status == CommitmentStatus.SCHEDULED }
            .mapNotNull { CalendarEventFactory.from(it, reminderMinutes) }
            .filter { it.reminderAtMillis > nowMillis }
            .toList()
}
