package cn.edu.csu.loogic.app.ui

import cn.edu.csu.loogic.core.calendar.CalendarEventSpec

/**
 * 日历页定位逻辑（纯函数，便于 JVM 单测）。
 *
 * 提醒通知带承诺 ID；日历页据此在已排期事件列表里找到目标行并滚动过去。
 * 找不到（例如事件已被删除）返回 -1，由调用方忽略，不抛异常。
 */
internal object CalendarLocator {

    fun indexOf(events: List<CalendarEventSpec>, targetCommitmentId: String?): Int {
        if (targetCommitmentId == null) return -1
        return events.indexOfFirst { it.commitmentId == targetCommitmentId }
    }
}
