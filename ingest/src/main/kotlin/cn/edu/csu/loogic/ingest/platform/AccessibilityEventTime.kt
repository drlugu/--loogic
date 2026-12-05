package cn.edu.csu.loogic.ingest.platform

/**
 * 无障碍事件的「事件时间」换算。
 *
 * `AccessibilityEvent.eventTime` 是 **开机以来的 uptime 毫秒**，不是 Unix 时间戳。
 * 直接把它当 `postedAtMillis` 会让消息看起来像是 1970 年（或开机时刻）收到的，
 * 采集管线会按「超过最大保留时长」丢弃 —— 这是备用通道曾经整套失效的原因。
 *
 * 这里把 uptime 时间换算成 epoch 时间；拿不到可信值时退化为当前时间。
 */
object AccessibilityEventTime {

    fun toEpochMillis(
        eventUptimeMillis: Long,
        nowUptimeMillis: Long,
        nowEpochMillis: Long,
    ): Long {
        // 0 或未来时间都不可信（部分 ROM 不填 eventTime），退化为当前时间
        if (eventUptimeMillis <= 0L || eventUptimeMillis > nowUptimeMillis) return nowEpochMillis
        val age = nowUptimeMillis - eventUptimeMillis
        return (nowEpochMillis - age).coerceAtLeast(0L)
    }
}
