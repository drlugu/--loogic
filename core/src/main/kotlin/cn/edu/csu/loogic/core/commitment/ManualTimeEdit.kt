package cn.edu.csu.loogic.core.commitment

/**
 * 用户手动修正时间时的唯一构造点。
 *
 * 规则：
 * - 结束时间必须晚于开始时间，否则返回 null（由调用方提示，不静默纠正）；
 * - 时长 ≥ 24 小时按 DAY 精度（整天安排），否则按 HOUR；
 * - 时区沿用调用方注入的 IANA 时区，基准时间用消息接收时间，保持与自动解析一致。
 */
object ManualTimeEdit {

    const val DAY_MILLIS: Long = 24L * 60 * 60 * 1000

    fun window(
        raw: String,
        baseMillis: Long,
        startMillis: Long,
        endMillis: Long,
        parseZoneId: String,
    ): TimeExpr? {
        if (endMillis <= startMillis) return null
        val precision = if (endMillis - startMillis >= DAY_MILLIS) TimePrecision.DAY else TimePrecision.HOUR
        return TimeExpr.window(
            raw = raw,
            baseMillis = baseMillis,
            startMillis = startMillis,
            endMillis = endMillis,
            precision = precision,
            parseZoneId = parseZoneId,
        )
    }
}
