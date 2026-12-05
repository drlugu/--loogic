package cn.edu.csu.loogic.core.calendar

import cn.edu.csu.loogic.core.commitment.Commitment
import cn.edu.csu.loogic.core.commitment.CommitmentStatus
import cn.edu.csu.loogic.core.commitment.CommitmentScheduleMapper
import cn.edu.csu.loogic.core.commitment.Owner

/**
 * 写入系统日历所需的**纯数据**描述。
 *
 * 放在 core 而不是 Android 层，是为了让"什么该写、写成什么样"可以先被单元测试固定，
 * Android 侧只负责把 [CalendarEventSpec] 落成 `CalendarContract` 行。
 */
data class CalendarEventSpec(
    /** 来源承诺 ID，写进事件的 `SYNC_DATA1`/描述，便于反查与去重。 */
    val commitmentId: String,
    val title: String,
    val description: String,
    val startMillis: Long,
    val endMillis: Long,
    /** IANA 时区，写入事件时区字段。 */
    val timeZone: String,
    /** 提前多少分钟提醒；0 表示不提醒。 */
    val reminderMinutes: Int = 10,
) {
    init {
        require(commitmentId.isNotBlank()) { "日历事件必须能回链到承诺" }
        require(title.isNotBlank()) { "日历事件标题不能为空" }
        require(endMillis > startMillis) { "日历事件必须有正时长：[$startMillis, $endMillis)" }
        require(reminderMinutes >= 0) { "提醒分钟数不能为负：$reminderMinutes" }
    }

    /** 提醒触发时刻；用于 AlarmManager。 */
    val reminderAtMillis: Long get() = startMillis - reminderMinutes * 60_000L

    /** 是否为自然日区间（全天/多天）：界面与通知据此显示「XX 全天」而不是 00:00 起止。 */
    val isAllDay: Boolean get() = DayWindowMath.isAllDay(startMillis, endMillis, timeZone)
}

/**
 * 承诺 → 日历事件的唯一转换点。
 *
 * 三条硬规则：
 * 1. **只写已确认且无待确认项**的承诺（复用 `isReadyForCalendar`，状态机保证未确认不可写）；
 * 2. **只写有正时长的占用型事件**：截止任务不写日历（它是任务不是会议），
 *    精确时刻（点事件）也不写——给点事件凑一个时长等于伪造时间；
 * 3. 标题用事项内容，描述保留原文证据与责任人，保证可回溯。
 */
object CalendarEventFactory {

    const val DEFAULT_REMINDER_MINUTES: Int = 10

    fun from(commitment: Commitment, reminderMinutes: Int = DEFAULT_REMINDER_MINUTES): CalendarEventSpec? {
        if (!commitment.isReadyForCalendar) return null

        val time = commitment.time ?: return null
        if (time.isDeadline) return null

        val block = CommitmentScheduleMapper.toOccupancyBlock(commitment) ?: return null
        if (block.durationMillis <= 0L) return null

        return CalendarEventSpec(
            commitmentId = commitment.id,
            title = commitment.what,
            description = describe(commitment),
            startMillis = block.startMillis,
            endMillis = block.endMillis,
            timeZone = time.parseZoneId,
            reminderMinutes = reminderMinutes,
        )
    }

    private fun describe(commitment: Commitment): String = buildString {
        append("来自「应诺」的承诺\n")
        append("原文：").append(commitment.evidence.quote).append('\n')
        append("责任人：").append(ownerLabel(commitment.owner)).append('\n')
        if (commitment.place != null) append("地点：").append(commitment.place).append('\n')
        if (commitment.condition != null) append("条件：").append(commitment.condition).append('\n')
        append("承诺 ID：").append(commitment.id)
    }

    private fun ownerLabel(owner: Owner): String = when (owner) {
        is Owner.Self -> owner.displayName ?: "我"
        is Owner.Person -> owner.displayName
        is Owner.Group -> owner.displayName ?: "群"
        Owner.Unknown -> "未识别"
    }
}
