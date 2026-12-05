package cn.edu.csu.loogic.core.commitment

/**
 * 用户手动修正时间时的唯一构造点。
 *
 * 规则：
 * - 结束时间必须晚于开始时间，否则返回 null（由调用方提示，不静默纠正）；
 * - 区间两端都是当地零点（"全天"）或时长 ≥ 24 小时时按 DAY 精度（整天安排），否则按 HOUR；
 *   两端对齐当地零点的判断同时覆盖夏令时切换日（当地自然日可能只有 23/25 小时，T-84）；
 * - 时区沿用调用方注入的 IANA 时区，基准时间用消息接收时间，保持与自动解析一致。
 */
object ManualTimeEdit {

    const val DAY_MILLIS: Long = 24L * 60L * 60L * 1000L

    fun window(
        raw: String,
        baseMillis: Long,
        startMillis: Long,
        endMillis: Long,
        parseZoneId: String,
    ): TimeExpr? {
        if (endMillis <= startMillis) return null
        val precision = if (isDayAligned(parseZoneId, startMillis, endMillis) ||
            endMillis - startMillis >= DAY_MILLIS
        ) {
            TimePrecision.DAY
        } else {
            TimePrecision.HOUR
        }
        return TimeExpr.window(
            raw = raw,
            baseMillis = baseMillis,
            startMillis = startMillis,
            endMillis = endMillis,
            precision = precision,
            parseZoneId = parseZoneId,
        )
    }

    /** 区间两端是否都是该时区的当地零点（夏令时切换日同样按当地日历判断）。 */
    private fun isDayAligned(parseZoneId: String, startMillis: Long, endMillis: Long): Boolean {
        val zone = java.time.ZoneId.of(parseZoneId)
        val start = java.time.Instant.ofEpochMilli(startMillis).atZone(zone).toLocalTime()
        val end = java.time.Instant.ofEpochMilli(endMillis).atZone(zone).toLocalTime()
        return start == java.time.LocalTime.MIDNIGHT && end == java.time.LocalTime.MIDNIGHT
    }
}
